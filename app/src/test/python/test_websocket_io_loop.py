import asyncio
import json
import threading
import unittest

from pocketoptionapi import global_value
from pocketoptionapi.api import PocketOptionAPI
from pocketoptionapi.stable_api import PocketOption


class _SyncedTime:
    @staticmethod
    def is_synced():
        return True

    @staticmethod
    def get_server_native_time():
        return 1_700_000_100


class _RecordingSocket:
    def __init__(self, api):
        self.api = api
        self.operations = []

    async def send(self, message):
        self.operations.append(
            (asyncio.get_running_loop(), threading.get_ident(), message)
        )
        event = json.loads(message[2:])
        if event[0] == "loadHistoryPeriod":
            self.api.history_data = {
                "data": [{
                    "time": 1_700_000_040,
                    "open": 1.1,
                    "high": 1.2,
                    "low": 1.0,
                    "close": 1.15,
                }]
            }
            self.api._history_data_event.set()

    async def close(self):
        self.operations.append(
            (asyncio.get_running_loop(), threading.get_ident(), "close")
        )


class WebSocketIoLoopTest(unittest.TestCase):
    def setUp(self):
        self.previous_ssid = global_value.SSID
        self.previous_connected = global_value.websocket_is_connected
        global_value.SSID = '42["auth",{"sessionToken":"unit-test","uid":1}]'
        global_value.websocket_is_connected = True

        self.loop = asyncio.new_event_loop()
        self.loop_started = threading.Event()
        self.loop_thread_id = None

        def run_loop():
            self.loop_thread_id = threading.get_ident()
            asyncio.set_event_loop(self.loop)
            self.loop_started.set()
            self.loop.run_forever()

        self.loop_thread = threading.Thread(target=run_loop, daemon=True)
        self.loop_thread.start()
        self.assertTrue(self.loop_started.wait(timeout=2))

        self.api = PocketOptionAPI()
        self.api._io_loop = self.loop
        self.api.websocket_client._io_loop = self.loop
        self.api.time_sync = _SyncedTime()
        self.api.websocket_client.websocket = _RecordingSocket(self.api)

        self.pocket = PocketOption.__new__(PocketOption)
        self.pocket.api = self.api
        self.pocket._io_loop = self.loop

    def tearDown(self):
        global_value.SSID = self.previous_ssid
        global_value.websocket_is_connected = self.previous_connected
        self.loop.call_soon_threadsafe(self.loop.stop)
        self.loop_thread.join(timeout=2)
        if not self.loop.is_closed():
            self.loop.close()

    def test_subscribe_history_and_close_use_connection_loop(self):
        self.assertTrue(self.pocket.subscribe("EURUSD", 60))
        candles = self.pocket.get_historical_candles(
            "EURUSD", 60, offset=120, count_request=1
        )
        self.assertEqual(len(candles), 1)
        self.assertTrue(self.pocket.disconnect_websocket(timeout=2))

        operations = self.api.websocket_client.websocket.operations
        messages = [row[2] for row in operations]
        events = [json.loads(message[2:])[0] for message in messages if message != "close"]
        self.assertEqual(events, ["changeSymbol", "subfor", "loadHistoryPeriod"])
        self.assertTrue(all(row[0] is self.loop for row in operations))
        self.assertTrue(all(row[1] == self.loop_thread_id for row in operations))

    def test_sync_send_from_io_loop_is_rejected_without_cross_loop_send(self):
        result = {}
        completed = threading.Event()

        def invoke_from_io_loop():
            try:
                self.api.send_websocket_request("test", ["test"])
            except Exception as error:
                result["error"] = error
            finally:
                completed.set()

        self.loop.call_soon_threadsafe(invoke_from_io_loop)
        self.assertTrue(completed.wait(timeout=2))
        self.assertIsInstance(result.get("error"), RuntimeError)
        self.assertEqual(self.api.websocket_client.websocket.operations, [])

    def test_direct_websocket_send_from_foreign_loop_is_rejected(self):
        async def send_from_other_loop():
            await self.api.websocket_client.send_message('42["test"]')

        with self.assertRaises(RuntimeError):
            asyncio.run(send_from_other_loop())
        self.assertEqual(self.api.websocket_client.websocket.operations, [])

    def test_reconnect_subscription_uses_connection_loop(self):
        client = self.api.websocket_client
        client.api.current_asset = "EURUSD_otc"
        client.api.current_period = 60
        client._subscribed_market = None

        self.api._run_on_io_loop(client._restore_market_subscription())

        operations = client.websocket.operations
        self.assertEqual(
            [json.loads(row[2][2:])[0] for row in operations],
            ["changeSymbol", "subfor"],
        )
        self.assertTrue(all(row[0] is self.loop for row in operations))
        self.assertTrue(all(row[1] == self.loop_thread_id for row in operations))

    def test_api_instances_do_not_reuse_stale_server_time(self):
        another_api = PocketOptionAPI()

        self.assertIsNot(self.api.time_sync, another_api.time_sync)
        self.assertTrue(self.api.time_sync.is_synced())
        self.assertFalse(another_api.time_sync.is_synced())


if __name__ == "__main__":
    unittest.main()
