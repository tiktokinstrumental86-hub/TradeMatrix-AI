import importlib.util
import asyncio
import json
import pathlib
import sys
import time
import types
import unittest
from unittest.mock import patch


ROOT = pathlib.Path(__file__).resolve().parents[4]
PYTHON_ROOT = ROOT / "app" / "src" / "main" / "python"
sys.path.insert(0, str(PYTHON_ROOT))
BRIDGE_PATH = PYTHON_ROOT / "bridge.py"


def load_bridge():
    stable_api = types.ModuleType("pocketoptionapi.stable_api")
    stable_api.PocketOption = object
    sys.modules["pocketoptionapi.stable_api"] = stable_api
    spec = importlib.util.spec_from_file_location("trade_matrix_bridge", BRIDGE_PATH)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def load_websocket_client():
    websockets = types.ModuleType("websockets")
    websockets.__version__ = "12.0"
    websockets.connect = None
    sys.modules["websockets"] = websockets
    time_sync = types.ModuleType("pocketoptionapi.ws.objects.time_sync")
    time_sync.TimeSynchronizer = object
    sys.modules["pocketoptionapi.ws.objects.time_sync"] = time_sync
    from pocketoptionapi.ws.client import WebsocketClient

    return WebsocketClient


class BridgeAuthParserTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.bridge = load_bridge()

    def assert_parsed(self, raw):
        payload, error = self.bridge._extract_auth_object(raw)
        self.assertIsNone(error)
        self.assertIsInstance(payload, dict)
        return payload

    def test_full_socket_io_packet_with_additional_fields(self):
        payload = {
            "currentUrl": "cabinet/demo-quick-high-low",
            "isChart": 1,
            "lang": "ru",
            "uid": "123456",
            "sessionToken": "masked-session-token",
            "extraField": {"enabled": True},
        }
        raw = "42" + json.dumps(["auth", payload], ensure_ascii=False)
        self.assertEqual(self.assert_parsed(raw), payload)

    def test_multiline_json_and_field_order_are_supported(self):
        raw = """42[
          "auth",
          {
            "uid": 123456,
            "custom": {"enabled": true, "label": "say \\"hello\\""},
            "lang": "ru",
            "sessionToken": "masked-session-token"
          }
        ]"""
        parsed = self.assert_parsed(raw)
        self.assertEqual(parsed["uid"], 123456)
        self.assertEqual(parsed["custom"]["label"], 'say "hello"')

    def test_direct_json_object_from_devtools_is_supported(self):
        raw = """{
          "uid": 123456,
          "sessionToken": "masked-session-token",
          "lang": "ru"
        }"""
        self.assertEqual(
            self.assert_parsed(raw),
            {"uid": 123456, "sessionToken": "masked-session-token", "lang": "ru"},
        )

    def test_devtools_object_literal_is_supported_when_complete(self):
        parsed = self.assert_parsed(
            "{sessionToken: 'masked-session-token', uid: 123456, lang: 'ru'}"
        )
        self.assertEqual(parsed["sessionToken"], "masked-session-token")
        self.assertEqual(parsed["uid"], 123456)
        self.assertEqual(parsed["lang"], "ru")

    def test_formatted_devtools_auth_tree_is_supported(self):
        raw = """0: "auth"
1:
  sessionToken: "masked-session-token"
  uid: 123456
  lang: 'ru'
  custom: { enabled: true, label: "say \\"hello\\"" }
"""
        parsed = self.assert_parsed(raw)
        self.assertEqual(parsed["sessionToken"], "masked-session-token")
        self.assertEqual(parsed["uid"], 123456)
        self.assertEqual(parsed["lang"], "ru")
        self.assertEqual(parsed["custom"], {"enabled": True, "label": 'say "hello"'})

    def test_imports_latest_demo_auth_frame_from_har_websocket_messages(self):
        packet = (
            '42["auth",{"sessionToken":"masked-session-token","uid":123456,'
            '"isDemo":1,"platform":9}]'
        )
        har = {
            "log": {
                "entries": [
                    {
                        "_webSocketMessages": [
                            {"type": "send", "data": '42["hello"]'},
                            {"type": "send", "data": packet},
                        ]
                    }
                ]
            }
        }

        result = json.loads(self.bridge.extract_imported_auth(json.dumps(har)))

        self.assertTrue(result["ok"])
        parsed_packet = json.loads(result["auth_packet"][2:])
        self.assertEqual(parsed_packet[0], "auth")
        self.assertEqual(parsed_packet[1]["session"], "masked-session-token")
        self.assertEqual(parsed_packet[1]["uid"], 123456)
        self.assertEqual(parsed_packet[1]["isDemo"], 1)
        self.assertEqual(parsed_packet[1]["platform"], 9)

    def test_http_authorization_header_is_not_accepted_as_socket_auth(self):
        bearer = "bearer-secret-not-a-socket-auth"
        har = {
            "log": {
                "entries": [
                    {
                        "request": {
                            "url": "https://pocketoption.com/api/profile",
                            "headers": [
                                {"name": "Authorization", "value": f"Bearer {bearer}"}
                            ],
                        }
                    }
                ]
            }
        }

        result = json.loads(self.bridge.extract_imported_auth(json.dumps(har)))

        self.assertFalse(result["ok"])
        self.assertEqual(result["code"], "AUTH_NOT_FOUND")
        self.assertIn("Socket.IO AUTH", result["error"])
        self.assertNotIn(bearer, json.dumps(result))

    def test_websocket_auth_frame_without_required_demo_fields_is_rejected(self):
        frame = '42["auth",{"sessionToken":"masked-session-token","uid":123456}]'
        har = {
            "log": {
                "entries": [
                    {"_webSocketMessages": [{"type": "send", "data": frame}]}
                ]
            }
        }

        result = json.loads(self.bridge.extract_imported_auth(json.dumps(har)))

        self.assertFalse(result["ok"])
        self.assertEqual(result["code"], "DEMO_MODE_UNCONFIRMED")
        self.assertNotIn("masked-session-token", json.dumps(result))

    def test_import_rejects_real_auth_and_missing_platform(self):
        real_packet = (
            '42["auth",{"sessionToken":"masked-session-token","uid":123456,'
            '"isDemo":0,"platform":9}]'
        )
        missing_platform = (
            '42["auth",{"sessionToken":"masked-session-token","uid":123456,'
            '"isDemo":1}]'
        )

        real_result = json.loads(self.bridge.extract_imported_auth(real_packet))
        missing_platform_result = json.loads(
            self.bridge.extract_imported_auth(missing_platform)
        )

        self.assertFalse(real_result["ok"])
        self.assertEqual(real_result["code"], "REAL_ACCOUNT")
        self.assertIn("REAL", real_result["error"])
        self.assertFalse(missing_platform_result["ok"])
        self.assertIn("platform", missing_platform_result["error"])
        self.assertNotIn("masked-session-token", json.dumps(real_result))

    def test_import_does_not_infer_demo_mode_from_url(self):
        packet = (
            '42["auth",{"sessionToken":"masked-session-token","uid":123456,'
            '"platform":9,"currentUrl":"cabinet/demo-quick-high-low"}]'
        )

        result = json.loads(self.bridge.extract_imported_auth(packet))

        self.assertFalse(result["ok"])
        self.assertEqual(result["code"], "DEMO_MODE_UNCONFIRMED")
        self.assertIn("подтвердить DEMO", result["error"])
        self.assertNotIn("masked-session-token", json.dumps(result))

    def test_account_mode_requires_authorization_and_prefers_unambiguous_server_mode(self):
        bridge = self.bridge
        previous_mode = bridge.global_value.balance_type
        client = types.SimpleNamespace(is_demo=True)
        api = types.SimpleNamespace(
            api=types.SimpleNamespace(websocket_client=client)
        )
        try:
            bridge.global_value.balance_type = None
            self.assertEqual(
                bridge._reported_account_type(api, authorized=False),
                "UNKNOWN",
            )
            self.assertEqual(
                bridge._reported_account_type(api, authorized=True),
                "DEMO",
            )
            bridge.global_value.balance_type = False
            self.assertEqual(
                bridge._reported_account_type(api, authorized=True),
                "REAL",
            )
            bridge.global_value.balance_type = 2
            self.assertEqual(
                bridge._reported_account_type(api, authorized=True),
                "UNKNOWN",
            )
        finally:
            bridge.global_value.balance_type = previous_mode

    def test_import_rejects_ambiguous_demo_flag(self):
        packet = (
            '42["auth",{"sessionToken":"masked-session-token","uid":123456,'
            '"platform":9,"isDemo":2}]'
        )

        result = json.loads(self.bridge.extract_imported_auth(packet))

        self.assertFalse(result["ok"])
        self.assertEqual(result["code"], "DEMO_MODE_UNCONFIRMED")
        self.assertNotIn("masked-session-token", json.dumps(result))

    def test_import_does_not_fall_back_to_older_demo_auth_after_real_switch(self):
        old_demo = (
            '42["auth",{"sessionToken":"old-session","uid":123456,'
            '"platform":9,"isDemo":1}]'
        )
        current_real = (
            '42["auth",{"sessionToken":"current-session","uid":123456,'
            '"platform":9,"isDemo":0}]'
        )
        har_files = [
            {
                "log": {
                    "entries": [
                        {"_webSocketMessages": [{"type": "send", "data": old_demo}]}
                    ]
                }
            },
            {
                "log": {
                    "entries": [
                        {"_webSocketMessages": [{"type": "send", "data": current_real}]}
                    ]
                }
            },
        ]

        result = json.loads(self.bridge.extract_imported_auth(json.dumps(har_files)))

        self.assertFalse(result["ok"])
        self.assertEqual(result["code"], "REAL_ACCOUNT")
        self.assertNotIn("old-session", json.dumps(result))
        self.assertNotIn("current-session", json.dumps(result))

    def test_invalid_json_is_rejected(self):
        payload, error = self.bridge._extract_auth_object(
            '42["auth",{"sessionToken":"masked-session-token","uid":123}'
        )
        self.assertIsNone(payload)
        self.assertIn("auth", error)

    def test_missing_session_token_is_rejected(self):
        payload, error = self.bridge._extract_auth_object('42["auth",{"uid":123}]')
        self.assertIsNone(payload)
        self.assertIn("sessionToken", error)

    def test_missing_uid_is_rejected(self):
        payload, error = self.bridge._extract_auth_object(
            '42["auth",{"sessionToken":"masked-session-token"}]'
        )
        self.assertIsNone(payload)
        self.assertIn("uid", error)

    def test_incomplete_packet_and_ellipsis_are_rejected(self):
        for raw in (
            '42["auth",{"sessionToken":"masked-session-token","uid":123',
            '42["auth",{"sessionToken":"...","uid":123}]',
            '42["auth",{"sessionToken":"masked-session-token","uid":...}]',
        ):
            with self.subTest(raw=raw):
                payload, error = self.bridge._extract_auth_object(raw)
                self.assertIsNone(payload)
                self.assertIsNotNone(error)

    def test_server_success_confirms_authorization_and_assets(self):
        class AcceptedPocketOption:
            def __init__(self, _packet):
                self.api = types.SimpleNamespace(
                    websocket_client=types.SimpleNamespace(is_demo=True)
                )

            def connect(self):
                return True, None

            def check_connect(self):
                return True

            def is_time_synced(self):
                return True

            def get_assets(self):
                return {"EURUSD": {"is_available": True}}

            def get_server_timestamp(self):
                return 1_700_000_000

            def disconnect_websocket(self):
                return True

        packet = (
            '42["auth",{"sessionToken":"masked-session-token","uid":123,'
            '"platform":9,"isDemo":1}]'
        )
        with patch.object(self.bridge, "PocketOption", AcceptedPocketOption):
            self.bridge._api = None
            result = json.loads(self.bridge.connect(packet))

        self.assertTrue(result["ok"])
        self.assertEqual(result["authorization"], "CONFIRMED")
        self.assertTrue(result["assets"])
        self.assertNotIn("masked-session-token", json.dumps(result))

    def test_server_rejection_is_reported_without_echoing_credentials(self):
        class RejectedPocketOption:
            def __init__(self, _packet):
                pass

            def connect(self):
                return False, "Unauthorized: credentials rejected"

            def disconnect_websocket(self):
                return True

        packet = (
            '42["auth",{"sessionToken":"masked-session-token","uid":123,'
            '"platform":9,"isDemo":1}]'
        )
        with patch.object(self.bridge, "PocketOption", RejectedPocketOption):
            self.bridge._api = None
            result = json.loads(self.bridge.connect(packet))

        self.assertFalse(result["ok"])
        self.assertEqual(result["code"], "AUTH_REJECTED")
        self.assertNotIn("masked-session-token", json.dumps(result))

    def test_connection_error_does_not_echo_session_secret(self):
        secret = "sessionToken-do-not-log"

        class FailingPocketOption:
            def __init__(self, _packet):
                pass

            def connect(self):
                raise RuntimeError(secret)

            def disconnect_websocket(self):
                return True

        packet = (
            '42["auth",{"sessionToken":"' + secret + '","uid":123,'
            '"platform":9,"isDemo":1}]'
        )
        with patch.object(self.bridge, "PocketOption", FailingPocketOption):
            self.bridge._api = None
            result = json.loads(self.bridge.connect(packet))

        self.assertFalse(result["ok"])
        self.assertNotIn(secret, json.dumps(result))

    def test_unknown_account_mode_is_rejected_before_websocket_connection(self):
        class MustNotConnect:
            def __init__(self, _packet):
                raise AssertionError("WebSocket must not start without explicit Demo mode")

        packet = (
            '42["auth",{"sessionToken":"masked-session-token","uid":123,'
            '"platform":9,"currentUrl":"cabinet/demo-quick-high-low"}]'
        )
        with patch.object(self.bridge, "PocketOption", MustNotConnect):
            self.bridge._api = None
            result = json.loads(self.bridge.connect(packet))

        self.assertFalse(result["ok"])
        self.assertEqual(result["code"], "DEMO_MODE_UNCONFIRMED")

    def test_real_account_is_rejected_before_websocket_connection(self):
        class MustNotConnect:
            def __init__(self, _packet):
                raise AssertionError("WebSocket must not start for a REAL account")

        packet = (
            '42["auth",{"sessionToken":"masked-session-token","uid":123,'
            '"platform":9,"isDemo":0}]'
        )
        with patch.object(self.bridge, "PocketOption", MustNotConnect):
            self.bridge._api = None
            result = json.loads(self.bridge.connect(packet))

        self.assertFalse(result["ok"])
        self.assertEqual(result["code"], "REAL_ACCOUNT")
        self.assertEqual(
            result["error"],
            "Обнаружен REAL-счёт. Переключитесь на DEMO.",
        )

    def test_quote_returns_latest_real_tick_and_catalog_identifier(self):
        class ConnectedAPI:
            time_sync = types.SimpleNamespace(
                normalize_timestamp=lambda timestamp: timestamp - 7200
            )

            def check_connect(self):
                return True

            def is_time_synced(self):
                return True

            def get_realtime_ticks(self, asset, limit):
                self.request = (asset, limit)
                return [(1_700_007_200, 1.1), (1_700_007_201, 1.2)]

            def get_assets(self):
                return {"EURUSD_otc": {"id": 42, "is_available": True}}

            def get_server_timestamp(self):
                return 1_700_000_001

        api = ConnectedAPI()
        with patch.object(self.bridge, "_api", api):
            quote = json.loads(self.bridge.quote("EURUSD_otc"))

        self.assertTrue(quote["ok"])
        self.assertEqual(api.request, ("EURUSD_otc", 1))
        self.assertEqual(quote["symbol"], "EURUSD_otc")
        self.assertEqual(quote["asset_id"], "42")
        self.assertTrue(quote["is_otc"])
        self.assertEqual(quote["timestamp"], 1_700_000_001)
        self.assertEqual(quote["price"], 1.2)

    def test_quote_does_not_create_a_price_when_no_stream_tick_exists(self):
        class ConnectedAPI:
            def check_connect(self):
                return True

            def is_time_synced(self):
                return True

            def get_realtime_ticks(self, _asset, limit):
                return []

        with patch.object(self.bridge, "_api", ConnectedAPI()):
            quote = json.loads(self.bridge.quote("EURUSD"))

        self.assertFalse(quote["ok"])
        self.assertTrue(quote["connected"])
        self.assertNotIn("price", quote)

    def test_connected_status_requires_a_fresh_market_tick(self):
        class AuthenticatedAPI:
            current_asset = "EURUSD"

            def check_connect(self):
                return True

            def is_time_synced(self):
                return True

            def get_realtime_ticks(self, _asset, limit):
                self.asserted_limit = limit
                return []

            def get_server_timestamp(self):
                return 1_700_000_000

            def get_assets(self):
                return {}

        api = AuthenticatedAPI()
        with (
            patch.object(self.bridge, "_api", api),
            patch.object(
                self.bridge.global_value,
                "connection_phase",
                "Получение данных",
            ),
            patch.object(
                self.bridge.global_value, "websocket_transport_open", True
            ),
            patch.object(
                self.bridge.global_value, "authorization_confirmed", True
            ),
        ):
            marked = json.loads(self.bridge.mark_connected())
            status = json.loads(self.bridge.status())

        self.assertFalse(marked["ok"])
        self.assertEqual(marked["code"], "MARKET_DATA_UNAVAILABLE")
        self.assertFalse(status["connected"])
        self.assertTrue(status["authorized"])
        self.assertFalse(status["market_data_fresh"])

    def test_connected_diagnostics_require_all_live_connection_stages(self):
        class ConnectedAPI:
            current_asset = "EURUSD"
            time_sync = types.SimpleNamespace(normalize_timestamp=float)

            def check_connect(self):
                return True

            def is_time_synced(self):
                return True

            def get_realtime_ticks(self, _asset, limit):
                now = time.time()
                return [(now, 1.25)] if limit else []

            def get_server_timestamp(self):
                return time.time()

        api = ConnectedAPI()
        with (
            patch.object(self.bridge, "_api", api),
            patch.object(
                self.bridge.global_value, "authorization_confirmed", True
            ),
            patch.object(
                self.bridge.global_value, "first_market_tick_received", True
            ),
            patch.object(
                self.bridge.global_value, "websocket_transport_open", False
            ),
        ):
            with_closed_socket = json.loads(self.bridge.diagnostics())
            self.assertFalse(with_closed_socket["connected"])

            self.bridge.global_value.websocket_transport_open = True
            with_auth = json.loads(self.bridge.diagnostics())
            self.assertTrue(with_auth["connected"])

            self.bridge.global_value.authorization_confirmed = False
            without_auth = json.loads(self.bridge.diagnostics())
            self.assertFalse(without_auth["connected"])

            self.bridge.global_value.authorization_confirmed = True
            self.bridge.global_value.first_market_tick_received = False
            without_quote = json.loads(self.bridge.diagnostics())
            self.assertFalse(without_quote["connected"])

    def test_subscriptions_use_selected_symbol_and_candle_period(self):
        class ConnectedAPI:
            def __init__(self):
                self.subscriptions = []

            def check_connect(self):
                return True

            def get_assets(self):
                return {
                    "EURUSD": {"id": 10, "is_available": True},
                    "EURUSD_otc": {"id": 11, "is_available": True},
                }

            def subscribe(self, symbol, period):
                self.subscriptions.append((symbol, period))
                return True

        api = ConnectedAPI()
        with patch.object(self.bridge, "_api", api):
            ordinary = json.loads(self.bridge.subscribe("EURUSD", 60))
            otc = json.loads(self.bridge.subscribe("EURUSD_otc", 60))

        self.assertTrue(ordinary["ok"])
        self.assertTrue(otc["ok"])
        self.assertEqual(ordinary["asset_id"], "10")
        self.assertEqual(otc["asset_id"], "11")
        self.assertEqual(api.subscriptions, [("EURUSD", 60), ("EURUSD_otc", 60)])

    def test_market_returns_historical_candles_and_live_updates(self):
        class ConnectedAPI:
            def __init__(self):
                self.history_request = None
                self.time_sync = types.SimpleNamespace(
                    normalize_timestamp=lambda timestamp: timestamp
                )

            def check_connect(self):
                return True

            def is_time_synced(self):
                return True

            def get_historical_candles(self, symbol, period, offset, count_request):
                self.history_request = (symbol, period, offset, count_request)
                return [{"time": 1_700_000_000, "open": 1.1, "close": 1.2}]

            def get_realtime_ticks(self, symbol, limit):
                return [(1_700_000_001, 1.2)]

            def get_assets(self):
                return {"EURUSD": {"id": 10, "is_available": True}}

            def get_server_timestamp(self):
                return 1_700_000_001

        api = ConnectedAPI()
        with patch.object(self.bridge, "_api", api):
            result = json.loads(self.bridge.market("EURUSD", 60, 120, 1))

        self.assertTrue(result["ok"])
        self.assertEqual(api.history_request, ("EURUSD", 60, 120, 1))
        self.assertEqual(result["asset_id"], "10")
        self.assertEqual(result["candles"][0]["close"], 1.2)
        self.assertEqual(result["ticks"], [[1_700_000_001.0, 1.2]])

    def test_reconnect_resubscribes_current_asset_once(self):
        WebsocketClient = load_websocket_client()

        class FakeSocket:
            def __init__(self):
                self.messages = []

            async def send(self, message):
                self.messages.append(message)

        client = WebsocketClient.__new__(WebsocketClient)
        client.api = types.SimpleNamespace(current_asset="EURUSD_otc", current_period=60)
        client.websocket = FakeSocket()
        client._subscribed_market = None

        async def restore_twice():
            client._io_loop = asyncio.get_running_loop()
            await client._restore_market_subscription()
            await client._restore_market_subscription()

        asyncio.run(restore_twice())

        self.assertEqual(len(client.websocket.messages), 2)
        self.assertIn('"changeSymbol"', client.websocket.messages[0])
        self.assertIn("EURUSD_otc", client.websocket.messages[0])
        self.assertIn('"subfor"', client.websocket.messages[1])
        self.assertEqual(client._subscribed_market, ("EURUSD_otc", 60))

    def test_stream_disconnect_clears_the_subscription_for_recovery(self):
        WebsocketClient = load_websocket_client()

        class ClosedSocket:
            def __aiter__(self):
                return self

            async def __anext__(self):
                raise StopAsyncIteration

        client = WebsocketClient.__new__(WebsocketClient)
        client._subscribed_market = ("EURUSD", 60)
        client._shutdown_requested = False

        async def run_listener():
            client._io_loop = asyncio.get_running_loop()
            await client.websocket_listener(ClosedSocket())

        asyncio.run(run_listener())

        self.assertIsNone(client._subscribed_market)


if __name__ == "__main__":
    unittest.main()
