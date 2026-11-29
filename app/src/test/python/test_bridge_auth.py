import importlib.util
import json
import pathlib
import sys
import unittest


ROOT = pathlib.Path(__file__).resolve().parents[4]
PYTHON_ROOT = ROOT / "app" / "src" / "main" / "python"
sys.path.insert(0, str(PYTHON_ROOT))
BRIDGE_PATH = ROOT / "app" / "src" / "main" / "python" / "bridge.py"


def load_bridge():
    spec = importlib.util.spec_from_file_location("trade_matrix_bridge", BRIDGE_PATH)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class BridgeAuthParserTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.bridge = load_bridge()

    def test_full_socket_io_packet_is_preserved(self):
        payload = {
            "currentUrl": "cabinet/demo-quick-high-low",
            "isChart": 1,
            "lang": "ru",
            "sessionToken": "masked-session-token",
            "uid": "123456",
            "extraField": {"enabled": True},
        }
        raw = "42" + json.dumps(["auth", payload], ensure_ascii=False)
        parsed, error = self.bridge._extract_auth_object(raw)

        self.assertIsNone(error)
        self.assertEqual(parsed, payload)

    def test_malformed_packet_is_rejected(self):
        parsed, error = self.bridge._extract_auth_object('42["auth",{"uid":123}]')
        self.assertIsNotNone(parsed)
        self.assertIsNone(error)

    def test_direct_serialized_payload_is_supported(self):
        payload = {"session": "masked-session", "uid": 123, "lang": "ru"}
        parsed, error = self.bridge._extract_auth_object(json.dumps(payload))
        self.assertIsNone(error)
        self.assertEqual(parsed, payload)


if __name__ == "__main__":
    unittest.main()
