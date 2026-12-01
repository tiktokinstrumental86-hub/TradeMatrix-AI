import asyncio
from datetime import datetime, timedelta, timezone
from collections import deque
from email.utils import parsedate_to_datetime
import websockets
import json
import logging
import ssl
import time
import re
import pocketoptionapi.global_value as global_value
from pocketoptionapi.constants import REGION
from pocketoptionapi.ws.objects.time_sync import TimeSynchronizer
from typing import Optional, Dict, Any, List

logger = logging.getLogger(__name__)

_WS_VERSION = tuple(int(x) for x in websockets.__version__.split(".")[:2])
_HEADERS_KWARG = "additional_headers" if _WS_VERSION >= (13,) else "extra_headers"


class WebSocketError(Exception):
    pass

class AuthenticationError(WebSocketError):
    pass

class ConnectionError(WebSocketError):
    pass

class MessageError(WebSocketError):
    pass


class WebsocketClient:
    def __init__(self, api) -> None:
        self.api = api
        self._initialize_state()
        self._parse_ssid()

        self.region = REGION()
        self.url: Optional[str] = None
        self.connected = global_value.websocket_is_connected
        self.reconnect_attempts = 0
        self.base_delay = 1
        self._shutdown_requested = False
        self._subscribed_market = None
        self._io_loop = None

        self._order_event = asyncio.Event()
        self.orders_data = {}

    def _ensure_io_loop(self) -> None:
        if self._io_loop is None or asyncio.get_running_loop() is not self._io_loop:
            raise RuntimeError("WebSocket operation called outside its connection I/O loop")

    def _initialize_state(self) -> None:
        self.wait_second_message = False
        self.successCloseOrder = False
        self.history_data_ready = False
        self.updateStream = False
        self.updateHistoryNew = False
        self.history_data = None
        self.message = None
        self.ssid = global_value.SSID
        self.websocket = None
        self._post_auth_done = False

    def _parse_ssid(self) -> None:
        """Parse the complete 42["auth", {...}] packet as JSON."""
        try:
            ssid_str = self.ssid or ""
            text = ssid_str.strip().lstrip("\ufeff")
            if text.startswith("42"):
                text = text[2:]
            event = json.loads(text)
            if not isinstance(event, list) or len(event) < 2 or event[0] != "auth" or not isinstance(event[1], dict):
                raise ValueError("Packet is not a complete auth event")

            self.auth_payload = dict(event[1])
            session = self.auth_payload.get("sessionToken") or self.auth_payload.get("session")
            if not isinstance(session, str) or not session.strip() or session.strip() in ("...", "…", "<...>"):
                raise ValueError("Missing sessionToken")
            self.session = session
            uid = self.auth_payload.get("uid")
            if (
                isinstance(uid, bool)
                or not isinstance(uid, (str, int))
                or not str(uid).strip()
                or str(uid).strip() in ("...", "…", "<...>")
            ):
                raise ValueError("Missing uid")
            try:
                self.uid = int(uid) if isinstance(uid, str) and uid.isdigit() else uid
            except (TypeError, ValueError):
                self.uid = uid

            is_demo = self.auth_payload.get("isDemo")
            if isinstance(is_demo, bool):
                self.is_demo = is_demo
            elif is_demo is not None:
                self.is_demo = str(is_demo).lower() not in ("0", "false")
            else:
                current_url = str(self.auth_payload.get("currentUrl") or "").lower()
                self.is_demo = "/real-" not in current_url and "/live-" not in current_url

            logger.info("Auth packet parsed for %s mode", "DEMO" if self.is_demo else "REAL")

        except (TypeError, ValueError, json.JSONDecodeError) as error:
            logger.warning("Error parsing auth packet (%s)", type(error).__name__)
            raise ValueError("Invalid Pocket Option auth packet") from None

    def _build_auth_message(self) -> str:
        """Serialize the original auth object without exposing it in logs."""
        auth_payload = dict(self.auth_payload)
        auth_payload["session"] = self.session
        auth_payload["sessionToken"] = self.session
        auth_payload["uid"] = self.uid
        auth_payload["isDemo"] = 1 if self.is_demo else 0
        return f'42{json.dumps(["auth", auth_payload])}'

    # ------------------------------------------------------------------
    # Connection
    # ------------------------------------------------------------------

    async def websocket_listener(self, ws):
        self._ensure_io_loop()
        try:
            async for message in ws:
                await self.on_message(message)
        except Exception as e:
            logger.error("websocket_listener error (%s)", type(e).__name__)
            raise
        finally:
            global_value.websocket_is_connected = False
            global_value.websocket_transport_open = False
            global_value.authorization_confirmed = False
            self._subscribed_market = None
            if not self._shutdown_requested and not global_value.check_websocket_if_error:
                global_value.connection_phase = "Переподключение"

    async def send_ping(self, ws):
        self._ensure_io_loop()
        ping_interval = 20
        last_ping_time = time.time()

        while True:
            try:
                current_time = time.time()
                if current_time - last_ping_time >= ping_interval:
                    if not global_value.websocket_is_connected:
                        break
                    try:
                        await ws.send('42["ps"]')
                        last_ping_time = current_time
                    except Exception as e:
                        logger.error("Ping error (%s)", type(e).__name__)
                        global_value.websocket_is_connected = False
                        global_value.authorization_confirmed = False
                        self._subscribed_market = None
                        break
                await asyncio.sleep(1)
            except Exception as e:
                logger.error("Ping loop error (%s)", type(e).__name__)
                global_value.websocket_is_connected = False
                global_value.authorization_confirmed = False
                break

    async def connect(self):
        loop = asyncio.get_running_loop()
        api_loop = getattr(self.api, "_io_loop", None)
        if api_loop is not None and api_loop is not loop:
            raise RuntimeError("WebSocket connection must use the API I/O loop")
        self._io_loop = loop
        ssl_context = ssl.create_default_context()

        try:
            await self.api.close("TRY CLOSE CONNECTION")
        except Exception:
            pass

        available_servers = self._filter_servers()
        if not available_servers:
            raise ConnectionError("No servers available for this account type")

        # For real accounts: probe latencies in parallel and sort fastest-first
        # (this is the automatic zone/region detection — no need to hard-code regions).
        # For demo: order is already deterministic (primary EU first), no probe needed.
        if not self.is_demo and len(available_servers) > 1:
            available_servers = await self._sort_servers_by_latency(available_servers, ssl_context)

        while not global_value.websocket_is_connected and not global_value.check_websocket_if_error and not self._shutdown_requested:
            global_value.connection_phase = (
                "Подключение WebSocket" if self.reconnect_attempts == 0 else "Переподключение"
            )
            for url in available_servers:
                if global_value.websocket_is_connected:
                    break
                if global_value.check_websocket_if_error or self._shutdown_requested:
                    break
                try:
                    self.delay = min(self.base_delay * (2 ** self.reconnect_attempts), 10)
                    logger.info("WebSocket connection attempt (%s mode)", "REAL" if not self.is_demo else "DEMO")

                    ws_kwargs = {
                        _HEADERS_KWARG: self._get_headers(),
                        "open_timeout": 8,   # reduced from 30s — fast fail on unreachable servers
                        "ping_interval": None,
                        "ping_timeout": None,
                        "close_timeout": 5,
                        "max_size": 1_000_000,
                        "compression": None,
                    }
                    async with websockets.connect(
                        url, ssl=ssl_context, **ws_kwargs,
                    ) as ws:
                        self.websocket = ws
                        global_value.websocket_transport_open = True
                        global_value.authorization_confirmed = False
                        self.url = url
                        self._post_auth_done = False

                        self._sync_time_from_http_date(ws)

                        try:
                            # Python 3.11+: asyncio.wait() requires Tasks, not bare coroutines.
                            tasks = [
                                asyncio.create_task(self.websocket_listener(ws)),
                                asyncio.create_task(self.send_ping(ws)),
                            ]
                            done, pending = await asyncio.wait(tasks, return_when=asyncio.FIRST_COMPLETED)
                            for task in pending:
                                task.cancel()
                                try:
                                    await task
                                except asyncio.CancelledError:
                                    pass
                            for task in done:
                                exc = task.exception()
                                if exc:
                                    raise exc
                        except Exception as e:
                            logger.warning("WebSocket connection ended (%s)", type(e).__name__)
                            global_value.websocket_is_connected = False
                            self._subscribed_market = None
                            if not global_value.check_websocket_if_error:
                                self.reconnect_attempts += 1
                                global_value.connection_phase = "Переподключение"
                            continue
                        finally:
                            global_value.websocket_transport_open = False
                            global_value.authorization_confirmed = False
                            global_value.websocket_is_connected = False
                        if not global_value.websocket_is_connected and not global_value.check_websocket_if_error:
                            self._subscribed_market = None
                            self.reconnect_attempts += 1
                            global_value.connection_phase = "Переподключение"

                except Exception as e:
                    logger.warning("WebSocket connection failed (%s)", type(e).__name__)
                    self.reconnect_attempts += 1
                    global_value.connection_phase = "Переподключение"
                    await asyncio.sleep(self.delay)
                    continue

            if not global_value.websocket_is_connected and not global_value.check_websocket_if_error and not self._shutdown_requested:
                logger.warning("No WebSocket server accepted the connection; retrying")
                await asyncio.sleep(self.delay)

    def _filter_servers(self) -> List[str]:
        """Return the ordered candidate server list for the current SSID type.

        Demo  → EU servers only, deterministic order (primary first).
        Real  → all real servers in base order; connect() will sort by latency.
        """
        if self.is_demo:
            return self.region.get_demo_servers(randomize=False)
        return self.region.get_real_servers(randomize=False)

    async def _sort_servers_by_latency(
        self,
        servers: List[str],
        ssl_context: ssl.SSLContext,
        probe_timeout: float = 1.5,
    ) -> List[str]:
        """Probe all servers in parallel via TCP and sort fastest-first.

        Unreachable servers are appended at the end of the list so they are
        still tried as a last resort rather than silently dropped.
        """
        from urllib.parse import urlparse

        async def _probe(url: str) -> tuple:
            parsed = urlparse(url)
            host = parsed.hostname or ""
            port = parsed.port or 443
            t0 = time.monotonic()
            try:
                _, writer = await asyncio.wait_for(
                    asyncio.open_connection(host, port, ssl=ssl_context),
                    timeout=probe_timeout,
                )
                latency = time.monotonic() - t0
                writer.close()
                try:
                    await asyncio.wait_for(writer.wait_closed(), timeout=1.0)
                except Exception:
                    pass
                return latency, url
            except Exception:
                return float("inf"), url

        results = await asyncio.gather(*[_probe(u) for u in servers])
        results = sorted(results, key=lambda x: x[0])

        reachable = [(lat, url) for lat, url in results if lat != float("inf")]
        unreachable = [(lat, url) for lat, url in results if lat == float("inf")]

        if reachable:
            logger.info(
                "Server latency probe: %s",
                ", ".join(
                    f"{url.split('/')[2]} ({lat * 1000:.0f}ms)"
                    for lat, url in reachable
                ),
            )
        if unreachable:
            logger.debug(
                "Unreachable servers (will try last): %s",
                ", ".join(url.split("/")[2] for _, url in unreachable),
            )

        return [url for _, url in reachable] + [url for _, url in unreachable]

    def _sync_time_from_http_date(self, ws) -> None:
        """Extracts the Date header from the WS upgrade response for initial time sync."""
        try:
            headers = getattr(ws, 'response_headers', None)
            if headers is None:
                resp = getattr(ws, 'response', None)
                if resp is not None:
                    headers = getattr(resp, 'headers', None)
            if headers is None:
                logger.debug("No response headers available for initial time sync")
                return

            date_str = headers.get('Date')
            if not date_str:
                logger.debug("No Date header in WS upgrade response")
                return

            server_dt = parsedate_to_datetime(date_str)
            server_ts = server_dt.timestamp()
            self.api.time_sync.synchronize(server_ts)
            logger.info(f"Initial time sync from HTTP Date header: {date_str} -> {server_ts:.0f}")
        except Exception as e:
            logger.warning("Could not sync time from HTTP Date header (%s)", type(e).__name__)

    def _get_headers(self) -> Dict[str, str]:
        return {
            "Pragma": "no-cache",
            "Cache-Control": "no-cache",
            "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
            "Origin": "https://pocketoption.com",
            "Accept-Encoding": "gzip, deflate, br, zstd",
            "Accept-Language": "es-ES,es;q=0.9",
            "Sec-WebSocket-Extensions": "permessage-deflate; client_max_window_bits",
        }

    # ------------------------------------------------------------------
    # Messaging
    # ------------------------------------------------------------------

    async def send_message(self, message: str) -> None:
        self._ensure_io_loop()
        if not global_value.websocket_is_connected or self.websocket is None:
            raise ConnectionError("No active WebSocket connection")
        if message is not None:
            self.message = message
            try:
                await self.websocket.send(message)
                if message.startswith("42") and '"auth"' in message:
                    logger.debug("Sent auth event (session redacted)")
                else:
                    logger.debug("Sent Socket.IO message")
            except Exception as e:
                logger.error("Socket.IO send failed (%s)", type(e).__name__)
                raise ConnectionError("Socket.IO send failed") from None

    async def send_subfor(self, asset: str) -> None:
        """Sends the subfor subscription message for a given asset."""
        msg = f'42{json.dumps(["subfor", asset])}'
        await self.send_message(msg)
        logger.debug(f"subfor sent for {asset}")

    async def on_message(self, message) -> None:
        self._ensure_io_loop()
        if isinstance(message, bytes):
            try:
                message = message.decode("utf-8")
                json.loads(message)
            except (json.JSONDecodeError, UnicodeDecodeError):
                logger.debug(f"Undecodable binary message ({len(message)} bytes)")
            return

        await self._handle_text_message(message)

    async def on_error(self, error):
        logger.error("WebSocket transport error (%s)", type(error).__name__)
        global_value.websocket_is_connected = False
        global_value.authorization_confirmed = False
        global_value.websocket_error_reason = "WebSocket transport error"
        global_value.check_websocket_if_error = True
        global_value.connection_phase = "Ошибка подключения"

    async def on_close(self, error):
        logger.debug("WebSocket closed")
        global_value.websocket_is_connected = False
        global_value.websocket_transport_open = False
        global_value.authorization_confirmed = False
        self._subscribed_market = None
        global_value.connection_phase = "Ошибка подключения"

    # ------------------------------------------------------------------
    # Text message routing (Engine.IO / Socket.IO handshake + events)
    # ------------------------------------------------------------------

    async def _handle_text_message(self, message: str) -> None:
        self._ensure_io_loop()
        ws = self.websocket
        if ws is None:
            return
        if message.startswith('0{"sid":'):
            logger.debug("Handshake: open packet, sending 40")
            await ws.send("40")
        elif message == "2":
            await ws.send("3")
        elif message.startswith('40{"sid":'):
            logger.debug("Handshake: namespace connected, sending auth")
            global_value.connection_phase = "Авторизация"
            auth_msg = self._build_auth_message()
            logger.info("Sending auth event (session redacted)")
            await ws.send(auth_msg)
        elif message == "41":
            logger.error("Handshake: namespace disconnect (41) — credentials rejected")
            global_value.websocket_is_connected = False
            global_value.authorization_confirmed = False
            global_value.check_websocket_if_error = True
            global_value.connection_phase = "Ошибка подключения"
            global_value.websocket_error_reason = "Unauthorized: credentials rejected by server (namespace disconnect 41)"
            await ws.close()
        elif message.startswith("42"):
            try:
                event = json.loads(message[2:])
                if isinstance(event, list) and event:
                    event_type = event[0]
                    event_data = event[1] if len(event) > 1 else None
                    if event_type == "successauth":
                        if isinstance(event_data, dict):
                            global_value.account_id = event_data.get("id") or event_data.get("accountId") or event_data.get("uid")
                        global_value.authorization_confirmed = True
                        self.reconnect_attempts = 0
                        global_value.connection_phase = "Получение данных"
                        await self._mark_connected_and_post_auth()
                    elif event_type == "updateAssets":
                        await self._handle_assets_update(event_data)
                    elif event_type == "updateStream" and isinstance(event_data, list):
                        for stream_data in event_data:
                            if isinstance(stream_data, list) and len(stream_data) >= 3:
                                asset, timestamp, price = stream_data[0], stream_data[1], stream_data[2]
                                self.api.time_sync.synchronize(timestamp)
                                self.api._on_stream_tick(asset, timestamp, price)
                    elif event_type == "loadHistoryPeriodFast" and isinstance(event_data, dict):
                        self.api.history_data = event_data
                        self.api._history_data_event.set()
            except json.JSONDecodeError:
                if "NotAuthorized" in message:
                    await self._handle_unauthorized()
        elif message.startswith("451-["):
            await self._handle_451_message(message)
        elif message.startswith("42") and "NotAuthorized" in message:
            await self._handle_unauthorized()

    # ------------------------------------------------------------------
    # 451 binary-event handler
    # ------------------------------------------------------------------

    async def _handle_451_message(self, message: str) -> None:
        """Handles Socket.IO binary events: 451-["type", {_placeholder, num}]"""
        self._ensure_io_loop()
        try:
            json_part = message.split("-", 1)[1]
            msg_data = json.loads(json_part)
            msg_type = msg_data[0]
            logger.debug(f"451 message type: {msg_type}")

            ws = self.websocket
            if ws is None:
                return
            if len(msg_data) > 1 and isinstance(msg_data[1], dict) and msg_data[1].get("_placeholder"):
                try:
                    binary_data = await asyncio.wait_for(ws.recv(), timeout=5)
                    if isinstance(binary_data, bytes):
                        await self._decode_binary_message(binary_data, msg_type)
                except asyncio.TimeoutError:
                    logger.warning(f"Timeout waiting for binary data: {msg_type}")
                except Exception as e:
                    logger.error(
                        "Error receiving binary data for %s (%s)",
                        msg_type,
                        type(e).__name__,
                    )

        except Exception as e:
            logger.error("Error processing 451 message (%s)", type(e).__name__)

    async def _decode_binary_message(self, binary_data: bytes, msg_type: str) -> Any:
        """Decodes and dispatches binary message payloads by type."""
        try:
            decoded = binary_data.decode("utf-8")
            data = json.loads(decoded)
            logger.debug("Binary decoded (%s)", msg_type)

            if msg_type == "successauth":
                logger.info("Authentication successful")
                if isinstance(data, dict):
                    global_value.account_id = data.get("id") or data.get("accountId")
                global_value.authorization_confirmed = True
                self.reconnect_attempts = 0
                global_value.connection_phase = "Получение данных"
                await self._mark_connected_and_post_auth()
                return data

            elif msg_type == "updateAssets":
                await self._handle_assets_update(data)
                return data

            elif msg_type == "successupdateBalance":
                if isinstance(data, dict):
                    await self._handle_balance_update(data)
                return data

            elif msg_type == "updateStream":
                if isinstance(data, list) and data and isinstance(data[0], list):
                    stream_data = data[0]
                    if len(stream_data) >= 3:
                        asset, timestamp, price = stream_data[0], stream_data[1], stream_data[2]
                        self.api.time_sync.synchronize(timestamp)
                        self.api._on_stream_tick(asset, timestamp, price)
                return data

            elif msg_type == "loadHistoryPeriodFast":
                if isinstance(data, dict):
                    self.api.history_data = data
                    self.api._history_data_event.set()
                    logger.debug(f"loadHistoryPeriodFast received: {len(data.get('data', []))} candles")
                return data

            elif msg_type == "updateHistoryNewFast":
                if isinstance(data, dict) and "asset" in data:
                    self.api._on_history_new_fast(data)
                return data

            elif msg_type == "successopenOrder":
                if isinstance(data, dict):
                    order_id = data.get("id")
                    if order_id:
                        self.orders_data[order_id] = data
                    global_value.order_data = data
                    global_value.result = True
                    self.api._order_open_event.set()
                    logger.debug(f"Order opened: {data.get('id')}")
                else:
                    global_value.result = False
                    self.api._order_open_event.set()
                return data

            elif msg_type == "successcloseOrder":
                if isinstance(data, dict) and "deals" in data and isinstance(data["deals"], list):
                    for deal in data["deals"]:
                        if "id" in deal:
                            self.api._order_results[deal["id"]] = {"deals": [deal]}
                return data

            elif msg_type == "updateOpenedDeals":
                if isinstance(data, list):
                    self.api._opened_deals = data
                    logger.debug(f"Open deals updated: {len(data)} deals")
                return data

            elif msg_type == "updateClosedDeals":
                if isinstance(data, list):
                    self.api._closed_deals = data
                    logger.debug(f"Closed deals updated: {len(data)} deals")
                return data

            elif msg_type == "successupdatePending":
                if isinstance(data, list):
                    self.api._pending_deals = data
                return data

            elif msg_type == "chafor":
                if isinstance(data, list):
                    for item in data:
                        if isinstance(item, list) and len(item) >= 2:
                            self.api._sentiment[item[0]] = item[1]
                return data

            elif msg_type == "updateCharts":
                self.api._charts_data = data
                return data

            else:
                logger.debug(f"Unhandled binary message type: {msg_type}")

            return data

        except json.JSONDecodeError as e:
            logger.error(
                "JSON decode error for %s at position %s",
                msg_type,
                e.pos,
            )
            return None
        except Exception as e:
            logger.error(
                "Error processing binary %s (%s)",
                msg_type,
                type(e).__name__,
            )
            return None

    # ------------------------------------------------------------------
    # Handlers
    # ------------------------------------------------------------------

    async def _handle_assets_update(self, data) -> None:
        """Parses the updateAssets payload into a structured catalog.

        NOTE: Does NOT mark the connection as authenticated — only
        ``successauth`` is authoritative for that. In real-mode servers the
        assets catalog can arrive *before* auth is confirmed.
        """
        logger.debug("Assets update received")
        if isinstance(data, list):
            catalog = {}
            for asset_row in data:
                if isinstance(asset_row, list) and len(asset_row) >= 6:
                    asset_id = asset_row[0]
                    symbol = asset_row[1]
                    name = asset_row[2] if len(asset_row) > 2 else symbol
                    category = asset_row[3] if len(asset_row) > 3 else "unknown"
                    payout = asset_row[5] if len(asset_row) > 5 else 0
                    is_available = asset_row[14] if len(asset_row) > 14 else False
                    timeframes = asset_row[15] if len(asset_row) > 15 else []

                    catalog[symbol] = {
                        "id": asset_id,
                        "name": name,
                        "category": category,
                        "payout": payout,
                        "is_available": is_available,
                        "timeframes": timeframes,
                        "raw": asset_row,
                    }
            self.api._assets_catalog = catalog
            logger.info(f"Assets catalog loaded: {len(catalog)} assets")

    async def _handle_balance_update(self, data: Dict[str, Any]) -> None:
        if "uid" in data:
            global_value.balance_id = data["uid"]
        if "balance" in data:
            global_value.balance = data["balance"]
        if "isDemo" in data:
            global_value.balance_type = data["isDemo"]
        global_value.balance_updated = True
        logger.debug(f"Balance updated: {data.get('balance')}")

    async def _handle_unauthorized(self) -> None:
        logger.error("Unauthorized: please use a valid SSID")
        global_value.ssl_Mutual_exclusion = False
        global_value.websocket_is_connected = False
        global_value.authorization_confirmed = False
        global_value.check_websocket_if_error = True
        global_value.connection_phase = "Ошибка подключения"
        global_value.websocket_error_reason = "Unauthorized: please use a valid SSID"
        if self.websocket is not None:
            await self.websocket.close()

    async def on_open(self) -> None:
        if global_value.websocket_is_connected:
            return
        logger.info(f"Authenticated & connected to: {self.url}")
        global_value.authorization_confirmed = True
        global_value.websocket_is_connected = True

    async def _mark_connected_and_post_auth(self) -> None:
        await self.on_open()
        if self._post_auth_done:
            return
        self._post_auth_done = True
        try:
            await self._send_post_auth_messages()
            await self._restore_market_subscription()
        except Exception as e:
            logger.error("Post-auth setup failed (%s)", type(e).__name__)

    async def _restore_market_subscription(self) -> None:
        self._ensure_io_loop()
        asset = self.api.current_asset
        period = self.api.current_period
        ws = self.websocket
        if not asset or not period or ws is None:
            return
        market = (asset, period)
        if self._subscribed_market == market:
            return
        await ws.send(f'42{json.dumps(["changeSymbol", {"asset": asset, "period": period}], separators=(",", ":"))}')
        await ws.send(f"42{json.dumps(['subfor', asset], separators=(',', ':'))}")
        self._subscribed_market = market

    async def _send_post_auth_messages(self) -> None:
        self._ensure_io_loop()
        ws = self.websocket
        if ws is None:
            return
        messages = [
            '42["indicator/load"]',
            '42["favorite/load"]',
            '42["price-alert/load"]',
        ]
        for msg in messages:
            await ws.send(msg)
