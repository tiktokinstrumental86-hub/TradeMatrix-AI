import json
import logging
import threading
import time

import pocketoptionapi.global_value as global_value
from pocketoptionapi.stable_api import PocketOption


logging.disable(logging.CRITICAL)

_lock = threading.RLock()
_api = None


def _json(value):
    return json.dumps(value, ensure_ascii=False, default=str)


def connect(ssid):
    global _api
    with _lock:
        if not ssid or '"session"' not in ssid:
            return _json({
                "ok": False,
                "error": "SSID must contain a full 42[auth,...] Pocket Option session payload",
            })
        try:
            if _api is not None:
                try:
                    _api.disconnect_websocket()
                except Exception:
                    pass
            _api = PocketOption(ssid)
            ok, error = _api.connect()
            if not ok:
                return _json({"ok": False, "error": error or "Pocket Option rejected the session"})

            deadline = time.time() + 12
            while time.time() < deadline:
                if _api.check_connect() and _api.is_time_synced():
                    break
                time.sleep(0.1)

            if not _api.check_connect():
                return _json({"ok": False, "error": "Pocket Option did not confirm authentication"})
            if not _api.is_time_synced():
                return _json({"ok": False, "error": "Pocket Option time synchronization was not confirmed"})

            deadline = time.time() + 8
            assets = {}
            while time.time() < deadline:
                assets = _api.get_assets()
                if assets:
                    break
                time.sleep(0.1)

            account_id = getattr(global_value, "account_id", None)
            return _json({
                "ok": True,
                "account_id": str(account_id) if account_id is not None else None,
                "server_timestamp": _api.get_server_timestamp(),
                "assets": assets,
            })
        except Exception as exc:
            return _json({"ok": False, "error": str(exc)})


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

