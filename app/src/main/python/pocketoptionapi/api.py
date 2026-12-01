"""Module for Pocket Option API."""
import asyncio
from concurrent.futures import TimeoutError as FutureTimeoutError
import time
import json
import logging
import math
import threading
import requests
import ssl
from collections import deque
from typing import List, Optional, Dict, Any

from pocketoptionapi.ws.client import WebsocketClient
from pocketoptionapi.ws.channels.get_balances import Get_Balances
from pocketoptionapi.ws.channels.ssid import Ssid
from pocketoptionapi.ws.channels.candles import GetCandles
from pocketoptionapi.ws.channels.buyv3 import Buyv3
from pocketoptionapi.ws.objects.time_sync import TimeSynchronizer
from pocketoptionapi.ws.objects.candles import Candles
from pocketoptionapi.ws.channels.change_symbol import ChangeSymbol
import pocketoptionapi.global_value as global_value

logger = logging.getLogger(__name__)

STREAM_BUFFER_SIZE = 500


class PocketOptionAPI(object):
    """Core API class: WebSocket transport, state storage, simple tick buffers."""

    time_sync = TimeSynchronizer()
    candles = Candles()

    # Order tracking
    _order_results: Dict[str, dict] = {}

    def __init__(self, proxies=None):
        self.websocket_client = None
        self.websocket_thread = None
        self.session = requests.Session()
        self.session.verify = True
        self.session.trust_env = False
        self.proxies = proxies
        self.buy_successful = None

        self.time_sync = TimeSynchronizer()
        self.websocket_client = WebsocketClient(self)
        self._io_loop = None
        self._send_lock = threading.Lock()

        # Threading events for request-response patterns
        self._history_data_event = threading.Event()
        self._order_open_event = threading.Event()

        # Data set by WebSocket handlers in client.py
        self.history_data = None

        # Asset catalog from updateAssets
        self._assets_catalog: Dict[str, dict] = {}

        # Deals / orders
        self._opened_deals: list = []
        self._closed_deals: list = []
        self._pending_deals: list = []

        # Sentiment from chafor
        self._sentiment: Dict[str, float] = {}

        # Charts settings from updateCharts
        self._charts_data = None

        # Stream tick buffers: {asset: deque of (timestamp, price)}
        self._stream_buffers: Dict[str, deque] = {}

        # updateHistoryNewFast storage: {asset: dict}
        self._history_new_fast: Dict[str, dict] = {}

        # Current subscribed asset
        self.current_asset: Optional[str] = None
        self.current_period: Optional[int] = None
        self.websocket_client._subscribed_market = None

    @property
    def websocket(self):
        return self.websocket_client

    def send_websocket_request(self, name, msg, request_id="", no_force_send=True):
        data = f'42{json.dumps(msg)}'
        with self._send_lock:
            self._run_on_io_loop(self.websocket.send_message(data))
        logger.debug("send_websocket_request: name=%s", name)

    def send_subfor(self, asset: str):
        """Sends subfor subscription from a sync context (threaded)."""
        with self._send_lock:
            self._run_on_io_loop(self.websocket.send_subfor(asset))

    async def _send_market_subscription(self, asset: str, period: int) -> None:
        change_symbol = ["changeSymbol", {"asset": asset, "period": period}]
        await self.websocket.send_message(f'42{json.dumps(change_symbol)}')
        await self.websocket.send_subfor(asset)

    def subscribe_market(self, asset: str, period: int) -> None:
        """Send changeSymbol and subfor sequentially on the connection loop."""
        with self._send_lock:
            self._run_on_io_loop(self._send_market_subscription(asset, period))

    def _run_on_io_loop(self, coroutine, timeout: float = 10.0):
        loop = self._io_loop
        if loop is None or loop.is_closed() or not loop.is_running():
            coroutine.close()
            raise ConnectionError("WebSocket I/O loop is not running")

        try:
            current_loop = asyncio.get_running_loop()
        except RuntimeError:
            current_loop = None
        if current_loop is loop:
            coroutine.close()
            raise RuntimeError("Synchronous WebSocket operation called from its I/O loop")

        try:
            future = asyncio.run_coroutine_threadsafe(coroutine, loop)
        except Exception:
            coroutine.close()
            raise
        try:
            return future.result(timeout=timeout)
        except FutureTimeoutError:
            future.cancel()
            raise TimeoutError("Timed out waiting for WebSocket I/O loop") from None

    def run_websocket_loop(self):
        """Own the connection loop until the WebSocket client exits."""
        global_value.websocket_is_connected = False
        global_value.websocket_transport_open = False
        global_value.authorization_confirmed = False
        global_value.first_market_tick_received = False
        global_value.check_websocket_if_error = False
        global_value.websocket_error_reason = None

        loop = asyncio.new_event_loop()
        self._io_loop = loop
        asyncio.set_event_loop(loop)
        try:
            loop.run_until_complete(self.websocket.connect())
        except Exception as error:
            logger.error(
                "WebSocket connection loop failed (%s)",
                type(error).__name__,
            )
            global_value.check_websocket_if_error = True
            global_value.websocket_error_reason = (
                f"WebSocket connection failed ({type(error).__name__})"
            )
        finally:
            pending = asyncio.all_tasks(loop)
            for task in pending:
                task.cancel()
            if pending:
                loop.run_until_complete(
                    asyncio.gather(*pending, return_exceptions=True)
                )
            loop.run_until_complete(loop.shutdown_asyncgens())
            self._io_loop = None
            asyncio.set_event_loop(None)
            loop.close()
            self.websocket_client._io_loop = None

    def start_websocket(self, timeout: float = 30.0):
        """Start the connection loop in a thread and wait for auth or failure."""
        self.websocket_thread = threading.Thread(
            target=self.run_websocket_loop, daemon=True
        )
        self.websocket_thread.start()
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            if global_value.check_websocket_if_error:
                return False, global_value.websocket_error_reason
            if global_value.websocket_is_connected:
                return True, None
            time.sleep(0.1)
        return False, "Connection timeout"

    def connect(self):
        global_value.ssl_Mutual_exclusion = False
        global_value.ssl_Mutual_exclusion_write = False

        check_websocket, websocket_reason = self.start_websocket()
        if not check_websocket:
            return check_websocket, websocket_reason

        deadline = time.monotonic() + 12.0
        while time.monotonic() < deadline:
            if self.time_sync.is_synced():
                return True, None
            if global_value.check_websocket_if_error:
                return False, global_value.websocket_error_reason
            time.sleep(0.1)
        return False, "Pocket Option time synchronization timeout"

    async def close(self, error=None):
        await self.websocket.on_close(error)

    def websocket_alive(self):
        return self.websocket_thread is not None and self.websocket_thread.is_alive()

    # ------------------------------------------------------------------
    # Channel properties
    # ------------------------------------------------------------------

    @property
    def get_balances(self):
        return Get_Balances(self)

    @property
    def buyv3(self):
        return Buyv3(self)

    @property
    def getcandles(self):
        return GetCandles(self)

    @property
    def change_symbol(self):
        return ChangeSymbol(self)

    # ------------------------------------------------------------------
    # Time sync helpers
    # ------------------------------------------------------------------

    @property
    def synced_datetime(self):
        try:
            if self.time_sync is not None:
                return self.time_sync.get_synced_datetime()
        except Exception as e:
            logger.error(f"synced_datetime error: {e}")
        return None

    @property
    def synced_timestamp(self):
        return self.time_sync.get_synced_time()

    # ------------------------------------------------------------------
    # Stream tick buffer (called from WebsocketClient)
    # ------------------------------------------------------------------

    def _on_stream_tick(self, asset: str, timestamp: float, price: float) -> None:
        """Stores a real-time tick in the per-asset ring buffer."""
        try:
            timestamp = float(timestamp)
            price = float(price)
        except (TypeError, ValueError):
            return
        if (
            not math.isfinite(timestamp)
            or not math.isfinite(price)
            or timestamp <= 0
            or price <= 0
        ):
            return
        global_value.first_market_tick_received = True
        if asset not in self._stream_buffers:
            self._stream_buffers[asset] = deque(maxlen=STREAM_BUFFER_SIZE)
        ticks = self._stream_buffers[asset]
        tick = (timestamp, price)
        if not ticks or ticks[-1] != tick:
            ticks.append(tick)

    def _on_history_new_fast(self, data: dict) -> None:
        """Stores updateHistoryNewFast data for the asset."""
        asset = data.get("asset")
        if asset:
            self._history_new_fast[asset] = data
            logger.debug(f"updateHistoryNewFast stored for {asset}: "
                         f"{len(data.get('history', []))} ticks, period={data.get('period')}")

    def get_stream_ticks(self, asset: str, limit: Optional[int] = None) -> List[tuple]:
        """Returns recent (timestamp, price) ticks for an asset."""
        buf = self._stream_buffers.get(asset, deque())
        ticks = list(buf)
        if limit and limit > 0:
            ticks = ticks[-limit:]
        return ticks
