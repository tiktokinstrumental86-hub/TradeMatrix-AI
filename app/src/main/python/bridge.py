import json
import logging
import threading
import time
import re

import pocketoptionapi.global_value as global_value
from pocketoptionapi.stable_api import PocketOption


logging.disable(logging.CRITICAL)

_lock = threading.RLock()
_api = None


def _json(value):
    return json.dumps(value, ensure_ascii=False, default=str)


def _extract_auth_object(raw):
    text = raw.strip()
    if not text:
        return None, "Полный пакет авторизации не введён"

    text = text.lstrip("\ufeff")
    if text.startswith("42["):
        text = text
    else:
        match = re.search(r'(42)\s*(\["auth"\s*,\s*\{.*\}\])', text, re.DOTALL)
        if match:
            text = match.group(1) + match.group(2)
    if text.startswith("42"):
        text = text[2:]

    candidates = []
    candidates.append(text)
    try:
        direct = json.loads(text)
        if isinstance(direct, dict):
            if direct.get("sessionToken") or direct.get("session"):
                return direct, None
    except Exception:
        pass
    match = re.search(r'(\["auth"\s*,\s*\{.*\}\])', text, re.DOTALL)
    if match:
        candidates.insert(0, match.group(1))

    for candidate in candidates:
        try:
            parsed = json.loads(candidate)
            if isinstance(parsed, list) and len(parsed) >= 2 and parsed[0] == "auth":
                payload = parsed[1]
                if isinstance(payload, dict):
                    return payload, None
        except Exception:
            pass

    return None, 'Пакет должен содержать событие Socket.IO "auth" и объект JSON'


def connect(ssid):
    global _api
    with _lock:
        payload, parse_error = _extract_auth_object(ssid)
        if parse_error:
            return _json({"ok": False, "code": "AUTH_PARSE_ERROR", "error": parse_error})

        session = payload.get("sessionToken") or payload.get("session")
        if not isinstance(session, str) or not session.strip():
            return _json({
                "ok": False,
                "code": "AUTH_PARSE_ERROR",
                "error": "В пакете отсутствует обязательный параметр sessionToken",
            })
        uid = payload.get("uid")
        if uid is None:
            return _json({
                "ok": False,
                "code": "AUTH_PARSE_ERROR",
                "error": "В пакете отсутствует обязательный параметр uid",
            })

        normalized = dict(payload)
        normalized["session"] = session
        normalized["sessionToken"] = session
        normalized["uid"] = uid
        if "isDemo" not in normalized:
            current_url = str(normalized.get("currentUrl") or "")
            normalized["isDemo"] = 0 if "/real-" in current_url or "/live-" in current_url else 1
        normalized_packet = "42" + json.dumps(["auth", normalized], ensure_ascii=False, separators=(",", ":"))
        try:
            global_value.account_id = None
            if _api is not None:
                try:
                    _api.disconnect_websocket()
                except Exception:
                    pass
            _api = PocketOption(normalized_packet)
            ok, error = _api.connect()
            if not ok:
                reason = str(error or "")
                code = "AUTH_REJECTED" if "Unauthorized" in reason or "rejected" in reason.lower() or "auth" in reason.lower() else "WEBSOCKET_CONNECT_ERROR"
                if "timeout" in reason.lower():
                    code = "AUTH_TIMEOUT"
                return _json({"ok": False, "code": code, "error": reason or "Pocket Option отклонила сеанс"})

            deadline = time.time() + 12
            while time.time() < deadline:
                if _api.check_connect() and _api.is_time_synced():
                    break
                time.sleep(0.1)

            if not _api.check_connect():
                return _json({"ok": False, "code": "AUTH_TIMEOUT", "error": "Pocket Option не подтвердила авторизацию за отведённое время"})
            if not _api.is_time_synced():
                return _json({"ok": False, "code": "ENGINE_IO_ERROR", "error": "Pocket Option не подтвердила синхронизацию времени"})

            deadline = time.time() + 8
            assets = {}
            while time.time() < deadline:
                assets = _api.get_assets()
                if assets:
                    break
                time.sleep(0.1)

            account_id = getattr(global_value, "account_id", None)
            account_type = "REAL" if not normalized.get("isDemo") else "DEMO"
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
            return _json({"ok": False, "code": "PYTHON_BRIDGE_ERROR", "error": str(exc)})


def disconnect():
    global _api
    with _lock:
        if _api is None:
            return _json({"ok": True})
        try:
            _api.disconnect_websocket()
        except Exception:
            pass
        _api = None
    return _json({"ok": True})


def subscribe(asset, period):
    with _lock:
        if _api is None:
            return _json({"ok": False, "error": "Not connected"})
        if not _api.check_connect():
            return _json({"ok": False, "error": "Pocket Option connection is lost"})
        try:
            ok = _api.subscribe(str(asset), int(period))
            return _json({"ok": bool(ok)})
        except Exception as exc:
            return _json({"ok": False, "error": str(exc)})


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
            return _json({"ok": False, "error": str(exc)})


def status():
    with _lock:
        if _api is None:
            return _json({
                "ok": True,
                "connected": False,
                "authorized": False,
                "websocket": "DISCONNECTED",
                "time_synced": False,
                "server_timestamp": 0,
            })
        try:
            connected = bool(_api.check_connect())
            synced = bool(_api.is_time_synced())
            return _json({
                "ok": True,
                "connected": connected,
                "authorized": connected,
                "websocket": "CONNECTED" if connected else "DISCONNECTED",
                "time_synced": synced,
                "server_timestamp": _api.get_server_timestamp() if synced else 0,
                "assets": _api.get_assets(),
            })
        except Exception as exc:
            return _json({"ok": False, "error": str(exc)})


def market(asset, period, offset, count_request):
    with _lock:
        if _api is None:
            return _json({"ok": False, "error": "Not connected"})
        if not _api.check_connect():
            return _json({"ok": False, "error": "Pocket Option connection is lost"})
        if not _api.is_time_synced():
            return _json({"ok": False, "error": "Pocket Option time synchronization is unavailable"})
        try:
            ticks = _api.get_realtime_ticks(str(asset), limit=500)
            candles = _api.get_historical_candles(
                str(asset),
                int(period),
                offset=int(offset),
                count_request=int(count_request),
            )
            return _json({
                "ok": True,
                "connected": bool(_api.check_connect()),
                "time_synced": bool(_api.is_time_synced()),
                "server_timestamp": _api.get_server_timestamp(),
                "ticks": [[float(t[0]), float(t[1])] for t in ticks],
                "candles": candles or [],
            })
        except Exception as exc:
            return _json({"ok": False, "error": str(exc)})

