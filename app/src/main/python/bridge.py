import json
import logging
import threading
import time
import re

import pocketoptionapi.global_value as global_value
from pocketoptionapi.stable_api import PocketOption


logging.disable(logging.CRITICAL)

_lock = threading.RLock()
_market_request_lock = threading.Lock()
_api = None


def _json(value):
    return json.dumps(value, ensure_ascii=False, default=str)


def _find_object_end(text, start):
    depth = 0
    quote = None
    escaped = False
    for index in range(start, len(text)):
        char = text[index]
        if quote:
            if escaped:
                escaped = False
            elif char == "\\":
                escaped = True
            elif char == quote:
                quote = None
        elif char in ("'", '"'):
            quote = char
        elif char == "{":
            depth += 1
        elif char == "}":
            depth -= 1
            if depth == 0:
                return index + 1
    return None


def _rewrite_devtools_object(text):
    """Convert the JSON-like object notation shown by DevTools into JSON."""
    result = []
    index = 0
    while index < len(text):
        char = text[index]
        if char == '"':
            start = index
            index += 1
            escaped = False
            while index < len(text):
                current = text[index]
                index += 1
                if escaped:
                    escaped = False
                elif current == "\\":
                    escaped = True
                elif current == '"':
                    break
            result.append(text[start:index])
            continue

        if char == "'":
            index += 1
            value = []
            while index < len(text):
                current = text[index]
                index += 1
                if current == "'":
                    break
                if current != "\\":
                    value.append(current)
                    continue
                if index >= len(text):
                    return None
                escaped = text[index]
                index += 1
                replacements = {
                    "n": "\n",
                    "r": "\r",
                    "t": "\t",
                    "b": "\b",
                    "f": "\f",
                    "v": "\v",
                    "0": "\0",
                }
                if escaped == "u" and index + 4 <= len(text):
                    try:
                        value.append(chr(int(text[index:index + 4], 16)))
                        index += 4
                    except ValueError:
                        return None
                elif escaped in replacements:
                    value.append(replacements[escaped])
                elif escaped in ("\\", "'", '"', "/"):
                    value.append(escaped)
                elif escaped in ("\n", "\r"):
                    if escaped == "\r" and index < len(text) and text[index] == "\n":
                        index += 1
                else:
                    value.append(escaped)
            else:
                return None
            result.append(json.dumps("".join(value), ensure_ascii=False))
            continue

        if char.isalpha() or char in "_$":
            end = index + 1
            while end < len(text) and (text[end].isalnum() or text[end] in "_$"):
                end += 1
            token = text[index:end]
            colon = end
            while colon < len(text) and text[colon].isspace():
                colon += 1
            result.append(json.dumps(token) if colon < len(text) and text[colon] == ":" else token)
            index = end
            continue

        if char == ",":
            lookahead = index + 1
            while lookahead < len(text) and text[lookahead].isspace():
                lookahead += 1
            if lookahead < len(text) and text[lookahead] in "}]":
                index += 1
                continue

        result.append(char)
        index += 1
    return "".join(result)


def _insert_devtools_property_commas(text):
    result = []
    containers = []
    quote = None
    escaped = False
    for index, char in enumerate(text):
        if quote:
            if escaped:
                escaped = False
            elif char == "\\":
                escaped = True
            elif char == quote:
                quote = None
            result.append(char)
            continue

        if char == '"':
            quote = char
        elif char == "{":
            containers.append("{")
        elif char == "[":
            containers.append("[")
        elif char in "}]":
            if containers:
                containers.pop()
        elif char == "\n" and containers and containers[-1] == "{":
            previous = len(result) - 1
            while previous >= 0 and result[previous].isspace():
                previous -= 1
            following = index + 1
            while following < len(text) and text[following].isspace():
                following += 1
            next_is_property = re.match(r'"(?:\\.|[^"\\])*"\s*:', text[following:]) is not None
            if previous >= 0 and result[previous] not in "{,:" and next_is_property:
                result.append(",")
        result.append(char)
    return "".join(result)


def _parse_devtools_auth_tree(text):
    if not re.search(r"""(?m)^\s*(?:0|"0")\s*:\s*["']auth["']\s*,?\s*$""", text):
        return None
    match = re.search(r"""(?m)^\s*(?:1|"1")\s*:\s*""", text)
    if not match:
        return None

    return _parse_devtools_object(text[match.end():])


def _parse_devtools_object(text):
    value = text.strip()
    if value.startswith("{"):
        end = _find_object_end(value, 0)
        if end is None:
            return None
        value = value[:end]
    else:
        if not re.match(r"[A-Za-z_$][\w$]*\s*:", value):
            return None
        value = "{" + value.rstrip(",") + "}"

    rewritten = _rewrite_devtools_object(value)
    if rewritten is None:
        return None
    rewritten = _insert_devtools_property_commas(rewritten)
    try:
        parsed = json.loads(rewritten)
        return parsed if isinstance(parsed, dict) else None
    except (TypeError, ValueError):
        return None


def _extract_auth_object(raw):
    text = (raw or "").strip().lstrip("\ufeff")
    if not text:
        return None, "Полный пакет авторизации не введён"

    if re.match(r"^42(?=\s|\[)", text):
        text = re.sub(r"^42\s*", "", text, count=1)

    parsed = None
    try:
        parsed = json.loads(text)
    except (TypeError, ValueError):
        parsed = _parse_devtools_auth_tree(text)
        if parsed is None:
            parsed = _parse_devtools_object(text)

    if isinstance(parsed, list) and len(parsed) >= 2 and parsed[0] == "auth":
        payload = parsed[1]
    elif isinstance(parsed, dict) and parsed.get("0") == "auth":
        payload = parsed.get("1")
    elif isinstance(parsed, dict) and parsed.get("event") == "auth":
        payload = parsed.get("data")
    elif isinstance(parsed, dict):
        payload = parsed
    else:
        payload = _parse_devtools_auth_tree(text)

    if not isinstance(payload, dict):
        if "..." in text or "…" in text:
            return None, "Пакет неполный: удалите многоточие и скопируйте объект целиком"
        return None, 'Пакет должен содержать событие Socket.IO "auth" и полный JSON-объект'

    session = payload.get("sessionToken") or payload.get("session")
    if not isinstance(session, str) or not session.strip():
        return None, "В пакете отсутствует обязательный параметр sessionToken"
    if session.strip() in ("...", "…", "<...>"):
        return None, "Пакет неполный: значение sessionToken заменено многоточием"

    uid = payload.get("uid")
    if isinstance(uid, bool) or not isinstance(uid, (str, int)) or not str(uid).strip():
        return None, "В пакете отсутствует обязательный параметр uid"
    if str(uid).strip() in ("...", "…", "<...>"):
        return None, "Пакет неполный: значение uid заменено многоточием"
    return payload, None


def _find_json_array_end(text, start):
    stack = []
    quote = None
    escaped = False
    for index in range(start, len(text)):
        char = text[index]
        if quote:
            if escaped:
                escaped = False
            elif char == "\\":
                escaped = True
            elif char == quote:
                quote = None
        elif char in ("'", '"'):
            quote = char
        elif char in "[{":
            stack.append("]" if char == "[" else "}")
        elif char in "]}":
            if not stack or stack.pop() != char:
                return None
            if not stack:
                return index + 1
    return None


def _iter_imported_auth_payloads(value, depth=0):
    if depth > 64:
        return
    if isinstance(value, str):
        frame_count = 0
        for match in re.finditer(r"""42\s*(?=\[\s*["']auth["']\s*,)""", value):
            start = value.find("[", match.start(), match.end() + 1)
            end = _find_json_array_end(value, start)
            if end is None:
                continue
            payload, error = _extract_auth_object(value[match.start():end])
            if payload is not None:
                yield payload
            frame_count += 1
            if frame_count >= 1000:
                break

        stripped = value.strip()
        if stripped.startswith(("{", "[")):
            try:
                nested = json.loads(stripped)
            except (TypeError, ValueError):
                return
            yield from _iter_imported_auth_payloads(nested, depth + 1)
    elif isinstance(value, list):
        for item in value:
            yield from _iter_imported_auth_payloads(item, depth + 1)
    elif isinstance(value, dict):
        if value.get("event") == "auth" and isinstance(value.get("data"), dict):
            yield value["data"]
        for item in value.values():
            yield from _iter_imported_auth_payloads(item, depth + 1)


def extract_imported_auth(content):
    """Extract a current Demo auth frame from explicitly shared HAR/text."""
    if not isinstance(content, str) or not content.strip():
        return _json({"ok": False, "error": "Переданный файл или текст пуст"})
    if len(content) > 25 * 1024 * 1024:
        return _json({"ok": False, "error": "Файл слишком большой для импорта (лимит 25 МБ)"})

    try:
        root = json.loads(content)
    except (TypeError, ValueError):
        root = content

    candidates = list(_iter_imported_auth_payloads(root))
    if not candidates and root is not content:
        candidates = list(_iter_imported_auth_payloads(content))
    if not candidates:
        return _json({
            "ok": False,
            "code": "AUTH_NOT_FOUND",
            "error": 'В переданных данных не найден полный Socket.IO AUTH-пакет "42"',
        })

    payload = candidates[-1]
    demo_value = payload.get("isDemo")
    if isinstance(demo_value, bool):
        is_demo = demo_value
    elif isinstance(demo_value, (int, float)):
        if demo_value == 1:
            is_demo = True
        elif demo_value == 0:
            is_demo = False
        else:
            return _json({
                "ok": False,
                "code": "DEMO_MODE_UNCONFIRMED",
                "error": "Не удалось подтвердить DEMO-режим по данным сессии",
            })
    elif isinstance(demo_value, str) and demo_value.strip():
        normalized_demo = demo_value.strip().lower()
        if normalized_demo in ("1", "true", "demo", "yes"):
            is_demo = True
        elif normalized_demo in ("0", "false", "real", "live", "no"):
            is_demo = False
        else:
            return _json({
                "ok": False,
                "code": "DEMO_MODE_UNCONFIRMED",
                "error": "Не удалось подтвердить DEMO-режим по данным сессии",
            })
    else:
        return _json({
            "ok": False,
            "code": "DEMO_MODE_UNCONFIRMED",
            "error": "Не удалось подтвердить DEMO-режим по данным сессии",
        })
    if not is_demo:
        return _json({
            "ok": False,
            "code": "REAL_ACCOUNT",
            "error": "Обнаружен REAL-счёт. Переключитесь на DEMO.",
        })

    session = payload.get("sessionToken") or payload.get("session")
    uid = payload.get("uid")
    platform = payload.get("platform")
    if not isinstance(session, str) or not session.strip() or session.strip() in ("...", "…", "<...>"):
        return _json({
            "ok": False,
            "code": "AUTH_INVALID",
            "error": "В AUTH-пакете отсутствует корректный session",
        })
    if isinstance(uid, bool) or not isinstance(uid, (str, int)) or not str(uid).strip():
        return _json({
            "ok": False,
            "code": "AUTH_INVALID",
            "error": "В AUTH-пакете отсутствует корректный uid",
        })
    if str(uid).strip() in ("...", "…", "<...>"):
        return _json({
            "ok": False,
            "code": "AUTH_INVALID",
            "error": "В AUTH-пакете отсутствует корректный uid",
        })
    if isinstance(platform, bool) or not (
        isinstance(platform, int)
        or isinstance(platform, str) and platform.strip().isdigit()
    ):
        return _json({
            "ok": False,
            "code": "AUTH_INVALID",
            "error": "В AUTH-пакете отсутствует корректный platform",
        })

    normalized = dict(payload)
    normalized["session"] = session
    normalized["uid"] = uid
    normalized["isDemo"] = 1
    normalized["platform"] = int(platform)
    packet = "42" + json.dumps(
        ["auth", normalized],
        ensure_ascii=False,
        separators=(",", ":"),
    )
    return _json({"ok": True, "code": "DEMO_CONFIRMED", "auth_packet": packet})


def _disconnect_api():
    global _api
    if _api is not None:
        try:
            stopped = _api.disconnect_websocket()
        except Exception as exc:
            raise RuntimeError(
                f"WebSocket close failed ({type(exc).__name__})"
            ) from None
        if not stopped:
            raise RuntimeError("WebSocket close timed out")
    _api = None
    global_value.SSID = None
    global_value.websocket_is_connected = False
    global_value.websocket_transport_open = False
    global_value.authorization_confirmed = False
    global_value.first_market_tick_received = False
    global_value.balance_type = None


def _reported_account_type(api, authorized):
    if not authorized:
        return "UNKNOWN"

    server_mode = global_value.balance_type
    if isinstance(server_mode, bool):
        return "DEMO" if server_mode else "REAL"
    if isinstance(server_mode, (int, float)):
        if server_mode == 1:
            return "DEMO"
        if server_mode == 0:
            return "REAL"
    if isinstance(server_mode, str):
        normalized = server_mode.strip().lower()
        if normalized in ("1", "true", "demo", "yes"):
            return "DEMO"
        if normalized in ("0", "false", "real", "live", "no"):
            return "REAL"
    if server_mode is not None:
        return "UNKNOWN"

    client = getattr(getattr(api, "api", None), "websocket_client", None)
    auth_mode = getattr(client, "is_demo", None)
    if isinstance(auth_mode, bool):
        return "DEMO" if auth_mode else "REAL"
    return "UNKNOWN"


def connect(ssid):
    global _api
    with _lock:
        try:
            _disconnect_api()
        except Exception as exc:
            global_value.connection_phase = "Ошибка подключения"
            return _json({
                "ok": False,
                "code": "WEBSOCKET_CLOSE_ERROR",
                "error": str(exc),
            })
        global_value.connection_phase = "Проверка JSON"
        global_value.account_id = None
        payload, parse_error = _extract_auth_object(ssid)
        if parse_error:
            global_value.connection_phase = "Ошибка подключения"
            return _json({"ok": False, "code": "AUTH_PARSE_ERROR", "error": parse_error})

        session = payload.get("sessionToken") or payload.get("session")
        global_value.connection_phase = "Подготовка подключения"
        normalized = dict(payload)
        normalized["session"] = session
        normalized["sessionToken"] = session
        normalized["uid"] = payload["uid"]
        platform = payload.get("platform")
        if isinstance(platform, bool) or not (
            isinstance(platform, int)
            or isinstance(platform, str) and platform.strip().isdigit()
        ):
            global_value.connection_phase = "Ошибка подключения"
            return _json({
                "ok": False,
                "code": "AUTH_INVALID",
                "error": "В AUTH-пакете отсутствует корректный platform",
            })
        normalized["platform"] = int(platform)
        is_demo_value = payload.get("isDemo")
        if isinstance(is_demo_value, bool):
            is_demo = is_demo_value
            mode_confirmed = True
        elif isinstance(is_demo_value, (int, float)):
            if is_demo_value == 1:
                is_demo = True
                mode_confirmed = True
            elif is_demo_value == 0:
                is_demo = False
                mode_confirmed = True
            else:
                is_demo = False
                mode_confirmed = False
        elif isinstance(is_demo_value, str) and is_demo_value.strip():
            normalized_demo = is_demo_value.strip().lower()
            if normalized_demo in ("1", "true", "demo", "yes"):
                is_demo = True
                mode_confirmed = True
            elif normalized_demo in ("0", "false", "real", "live", "no"):
                is_demo = False
                mode_confirmed = True
            else:
                is_demo = False
                mode_confirmed = False
        else:
            is_demo = False
            mode_confirmed = False
        if not mode_confirmed:
            global_value.connection_phase = "Ошибка подключения"
            return _json({
                "ok": False,
                "code": "DEMO_MODE_UNCONFIRMED",
                "error": "Не удалось подтвердить DEMO-режим",
            })
        if not is_demo:
            global_value.connection_phase = "Ошибка подключения"
            return _json({
                "ok": False,
                "code": "REAL_ACCOUNT",
                "error": "Обнаружен REAL-счёт. Переключитесь на DEMO.",
            })
        normalized["isDemo"] = 1 if is_demo else 0
        normalized_packet = "42" + json.dumps(["auth", normalized], ensure_ascii=False, separators=(",", ":"))
        try:
            _api = PocketOption(normalized_packet)
            global_value.connection_phase = "Подключение WebSocket"
            ok, error = _api.connect()
            if not ok:
                reason = str(error or "")
                code = "AUTH_REJECTED" if "Unauthorized" in reason or "rejected" in reason.lower() or "auth" in reason.lower() else "WEBSOCKET_CONNECT_ERROR"
                if "timeout" in reason.lower():
                    code = "AUTH_TIMEOUT"
                _disconnect_api()
                global_value.connection_phase = "Ошибка подключения"
                message = (
                    "Сервер отклонил авторизацию. Проверьте DEMO-сессию и вставьте свежий пакет."
                    if code == "AUTH_REJECTED"
                    else "Не удалось подключиться к WebSocket Pocket Option."
                )
                return _json({"ok": False, "code": code, "error": message})

            global_value.connection_phase = "Получение данных"
            deadline = time.time() + 12
            while time.time() < deadline:
                if _api.check_connect() and _api.is_time_synced():
                    break
                time.sleep(0.1)

            if not _api.check_connect():
                _disconnect_api()
                global_value.connection_phase = "Ошибка подключения"
                return _json({"ok": False, "code": "AUTH_TIMEOUT", "error": "Pocket Option не подтвердила авторизацию за отведённое время"})
            if not _api.is_time_synced():
                _disconnect_api()
                global_value.connection_phase = "Ошибка подключения"
                return _json({"ok": False, "code": "ENGINE_IO_ERROR", "error": "Pocket Option не подтвердила синхронизацию времени"})

            deadline = time.time() + 8
            assets = {}
            while time.time() < deadline:
                assets = _api.get_assets()
                if assets:
                    break
                time.sleep(0.1)
            if not assets:
                _disconnect_api()
                global_value.connection_phase = "Ошибка подключения"
                return _json({"ok": False, "code": "MARKET_DATA_UNAVAILABLE", "error": "Авторизация подтверждена, но каталог рыночных данных не получен"})

            account_id = getattr(global_value, "account_id", None)
            account_type = _reported_account_type(_api, authorized=True)
            if account_type != "DEMO":
                _disconnect_api()
                global_value.connection_phase = "Ошибка подключения"
                code = "REAL_ACCOUNT" if account_type == "REAL" else "DEMO_MODE_UNCONFIRMED"
                return _json({
                    "ok": False,
                    "code": code,
                    "error": (
                        "Обнаружен REAL-счёт. Переключитесь на DEMO."
                        if code == "REAL_ACCOUNT"
                        else "Не удалось подтвердить DEMO-режим по принятому AUTH/ответу баланса"
                    ),
                })
            return _json({
                "ok": True,
                "account_id": str(account_id) if account_id is not None else None,
                "account_type": account_type,
                "authorization": "CONFIRMED",
                "websocket": "CONNECTED",
                "time_synced": bool(_api.is_time_synced()),
                "server_timestamp": _api.get_server_timestamp(),
                "assets": assets,
            })
        except Exception as exc:
            _disconnect_api()
            global_value.connection_phase = "Ошибка подключения"
            return _json({"ok": False, "code": "PYTHON_BRIDGE_ERROR", "error": f"Ошибка подключения ({type(exc).__name__})"})


def connection_phase():
    return _json({"phase": global_value.connection_phase})


def _has_fresh_market_tick(api):
    asset = getattr(api, "current_asset", None)
    if not asset:
        return False
    ticks = api.get_realtime_ticks(asset, limit=1)
    if not ticks:
        return False
    timestamp, price = ticks[-1]
    if not isinstance(timestamp, (int, float)) or not isinstance(price, (int, float)):
        return False
    timestamp = api.time_sync.normalize_timestamp(timestamp)
    age = api.get_server_timestamp() - timestamp
    return price > 0 and -5 <= age <= 60


def _normalize_candles(api, candles):
    normalized = []
    for candle in candles or []:
        item = dict(candle)
        key = "time" if "time" in item else "timestamp"
        if key in item:
            item[key] = api.time_sync.normalize_timestamp(item[key])
        normalized.append(item)
    return normalized


def mark_connected():
    with _lock:
        api = _api
        if (
            api is None
            or not global_value.websocket_transport_open
            or not global_value.authorization_confirmed
            or not api.check_connect()
        ):
            return _json({
                "ok": False,
                "code": "WEBSOCKET_NOT_AUTHORIZED",
                "error": "Pocket Option authorization is not confirmed",
            })
        if not api.is_time_synced():
            return _json({
                "ok": False,
                "code": "TIME_SYNC_UNAVAILABLE",
                "error": "Pocket Option server time is not synchronized",
            })
        if (
            not global_value.first_market_tick_received
            or not _has_fresh_market_tick(api)
        ):
            global_value.connection_phase = "Получение данных"
            return _json({
                "ok": False,
                "code": "MARKET_DATA_UNAVAILABLE",
                "error": "Waiting for a fresh Pocket Option market tick",
            })
        global_value.connection_phase = "Подключено"
        return _json({"ok": True})


def disconnect():
    with _lock:
        try:
            _disconnect_api()
        except Exception as exc:
            global_value.connection_phase = "Ошибка подключения"
            return _json({
                "ok": False,
                "code": "WEBSOCKET_CLOSE_ERROR",
                "error": str(exc),
            })
        global_value.connection_phase = "Отключено"
    return _json({"ok": True})


def subscribe(asset, period):
    with _lock:
        if _api is None:
            return _json({"ok": False, "error": "Not connected"})
        if not _api.check_connect():
            return _json({"ok": False, "error": "Pocket Option connection is lost"})
        try:
            symbol = str(asset)
            asset_info = _api.get_assets().get(symbol)
            if not asset_info or not asset_info.get("is_available"):
                return _json({"ok": False, "error": "Инструмент недоступен в текущем каталоге Pocket Option"})
            ok = _api.subscribe(symbol, int(period))
            return _json({
                "ok": bool(ok),
                "symbol": symbol,
                "asset_id": str(asset_info.get("id")) if asset_info.get("id") is not None else None,
                "is_otc": symbol.lower().endswith("_otc"),
            })
        except Exception as exc:
            return _json({"ok": False, "error": f"Subscription failed ({type(exc).__name__})"})


def deals():
    with _lock:
        if _api is None:
            return _json({"ok": False, "error": "Not connected"})
        if not _api.check_connect():
            return _json({"ok": False, "error": "Pocket Option connection is lost"})
        try:
            return _json({
                "ok": True,
                "open": _api.get_open_deals(),
                "closed": _api.get_closed_deals(),
                "pending": _api.get_pending_deals(),
            })
        except Exception as exc:
            return _json({"ok": False, "error": f"Deal status unavailable ({type(exc).__name__})"})


def status():
    with _lock:
        if _api is None:
            return _json({
                "ok": True,
                "connected": False,
                "api_available": False,
                "websocket_running": False,
                "authorized": False,
                "first_market_quote": False,
                "market_data_fresh": False,
                "websocket": "DISCONNECTED",
                "time_synced": False,
                "server_timestamp": 0,
            })
        try:
            websocket_running = bool(global_value.websocket_transport_open)
            authorized = bool(
                global_value.authorization_confirmed and _api.check_connect()
            )
            synced = bool(_api.is_time_synced())
            quote_received = bool(global_value.first_market_tick_received)
            market_data = bool(
                quote_received and synced and _has_fresh_market_tick(_api)
            )
            connected = bool(
                websocket_running and authorized and synced and market_data
            )
            return _json({
                "ok": True,
                "connected": connected,
                "api_available": True,
                "websocket_running": websocket_running,
                "authorized": authorized,
                "first_market_quote": quote_received,
                "market_data_fresh": market_data,
                "websocket": "CONNECTED" if websocket_running else "DISCONNECTED",
                "time_synced": synced,
                "server_timestamp": _api.get_server_timestamp() if synced else 0,
                "assets": _api.get_assets(),
            })
        except Exception as exc:
            return _json({"ok": False, "error": f"Connection status unavailable ({type(exc).__name__})"})


def diagnostics():
    """Return sanitized runtime stages without authentication payload values."""
    with _lock:
        api = _api
        if api is None:
            return _json({
                "ok": True,
                "api_available": False,
                "websocket_running": False,
                "authorized": False,
                "account_type": "UNKNOWN",
                "first_market_quote": False,
                "market_data_fresh": False,
                "connected": False,
                "phase": global_value.connection_phase,
            })
        try:
            websocket_running = bool(global_value.websocket_transport_open)
            authorized = bool(
                global_value.authorization_confirmed and api.check_connect()
            )
            account_type = _reported_account_type(api, authorized)
            time_synced = bool(api.is_time_synced())
            quote_received = bool(global_value.first_market_tick_received)
            market_data_fresh = bool(
                quote_received
                and time_synced
                and _has_fresh_market_tick(api)
            )
            return _json({
                "ok": True,
                "api_available": True,
                "websocket_running": websocket_running,
                "authorized": authorized,
                "account_type": account_type,
                "time_synced": time_synced,
                "first_market_quote": quote_received,
                "market_data_fresh": market_data_fresh,
                "connected": bool(
                    websocket_running
                    and authorized
                    and time_synced
                    and market_data_fresh
                ),
                "phase": global_value.connection_phase,
            })
        except Exception as exc:
            return _json({
                "ok": False,
                "error": f"Диагностика Pocket Option недоступна ({type(exc).__name__})",
            })


def quote(asset):
    with _lock:
        api = _api
    if api is None:
        return _json({"ok": False, "connected": False, "phase": global_value.connection_phase})
    try:
        if not api.check_connect():
            return _json({"ok": False, "connected": False, "phase": global_value.connection_phase})
        symbol = str(asset)
        ticks = api.get_realtime_ticks(symbol, limit=1)
        if not ticks:
            return _json({
                "ok": False,
                "connected": True,
                "time_synced": bool(api.is_time_synced()),
                "symbol": symbol,
                "phase": global_value.connection_phase,
            })
        timestamp, price = ticks[-1]
        if not isinstance(timestamp, (int, float)) or not isinstance(price, (int, float)):
            return _json({"ok": False, "connected": True, "symbol": symbol, "phase": global_value.connection_phase})
        timestamp = api.time_sync.normalize_timestamp(timestamp)
        asset_info = api.get_assets().get(symbol, {})
        return _json({
            "ok": True,
            "connected": True,
            "time_synced": bool(api.is_time_synced()),
            "symbol": symbol,
            "asset_id": str(asset_info.get("id")) if asset_info.get("id") is not None else None,
            "is_otc": symbol.lower().endswith("_otc"),
            "timestamp": float(timestamp),
            "price": float(price),
            "server_timestamp": api.get_server_timestamp(),
            "phase": global_value.connection_phase,
        })
    except Exception as exc:
        return _json({"ok": False, "connected": False, "phase": global_value.connection_phase, "error": f"Quote unavailable ({type(exc).__name__})"})


def market(asset, period, offset, count_request):
    with _lock:
        api = _api
    if api is None:
        return _json({"ok": False, "connected": False, "error": "Not connected"})
    if not api.check_connect():
        return _json({"ok": False, "connected": False, "error": "Pocket Option connection is lost"})
    if not api.is_time_synced():
        return _json({"ok": False, "connected": True, "time_synced": False, "error": "Pocket Option time synchronization is unavailable"})
    with _market_request_lock:
        try:
            symbol = str(asset)
            candles = api.get_historical_candles(
                symbol,
                int(period),
                offset=int(offset),
                count_request=int(count_request),
            )
            ticks = api.get_realtime_ticks(symbol, limit=500)
            asset_info = api.get_assets().get(symbol, {})
            if not ticks and not candles:
                return _json({
                    "ok": False,
                    "connected": bool(api.check_connect()),
                    "time_synced": bool(api.is_time_synced()),
                    "symbol": symbol,
                    "period": int(period),
                    "error": "Pocket Option не предоставила рыночные данные для выбранного инструмента",
                })
            return _json({
                "ok": True,
                "connected": bool(api.check_connect()),
                "time_synced": bool(api.is_time_synced()),
                "symbol": symbol,
                "asset_id": str(asset_info.get("id")) if asset_info.get("id") is not None else None,
                "is_otc": symbol.lower().endswith("_otc"),
                "period": int(period),
                "server_timestamp": api.get_server_timestamp(),
                "ticks": [
                    [api.time_sync.normalize_timestamp(t[0]), float(t[1])]
                    for t in ticks
                ],
                "candles": _normalize_candles(api, candles),
            })
        except Exception as exc:
            return _json({
                "ok": False,
                "connected": bool(api.check_connect()),
                "error": f"Market data request failed ({type(exc).__name__})",
            })

