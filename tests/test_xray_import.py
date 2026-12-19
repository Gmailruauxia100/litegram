import base64
import importlib.util
import json
from pathlib import Path
from unittest.mock import patch

import pytest

module = Path(__file__).resolve().parents[1] / "TMessagesProj/src/main/python/litegram_xray_import.py"
spec = importlib.util.spec_from_file_location("litegram_xray_import", module)
importer = importlib.util.module_from_spec(spec)
spec.loader.exec_module(importer)


def test_subscription_retains_valid_nodes_and_counts_skipped():
    body = "trojan://a%40b@example.com:443#First\nvless://abc@example.com:8443?type=ws&path=%2Fa#Second\nunknown://node"
    encoded = base64.urlsafe_b64encode(body.encode()).decode().rstrip("=")
    with patch.object(importer, "download", return_value=encoded) as download:
        result = json.loads(importer.parse("https://example.com/sub", "client", "device"))
        download.assert_called_once_with("https://example.com/sub", "client", "device")
    assert result["skipped"] == 1
    first, second = result["nodes"]
    assert first["config"]["settings"]["servers"][0]["password"] == "a@b"
    assert first["config"]["streamSettings"]["security"] == "tls"
    assert second["label"] == "Second"
    assert second["config"]["streamSettings"]["wsSettings"]["path"] == "/a"


def test_full_json_with_multiple_outbounds_is_one_profile():
    config = {"outbounds": [{"protocol": "socks"}, {"protocol": "blackhole"}],
              "routing": {"rules": [{"outboundTag": "block"}]}}
    assert json.loads(importer.parse(json.dumps(config)))["nodes"] == [{"label": "Xray", "config": config}]


def test_standard_base64_with_plus_and_slash():
    import base64
    raw = json.dumps({
        "remarks": "B64 Multi",
        "outbounds": [
            {"tag": "proxy", "protocol": "vless", "settings": {"vnext": []}},
            {"tag": "direct", "protocol": "freedom"},
        ],
        "routing": {"rules": [{"type": "field", "domain": ["geosite:cn"], "outboundTag": "direct"}]},
    })
    encoded = base64.b64encode(raw.encode("utf-8")).decode("ascii")
    result = json.loads(importer.parse(encoded))
    assert len(result["nodes"]) == 1
    assert len(result["nodes"][0]["config"]["outbounds"]) == 2
    assert "routing" in result["nodes"][0]["config"]


def test_empty_or_unsupported_subscription_rejected():
    with pytest.raises(ValueError):
        importer.parse("unknown://node")


def test_jsonc_multi_outbound_and_splithttp():
    jsonc = """
    // config with comments and trailing commas
    {
      "outbounds": [
        {"tag": "proxy-a", "protocol": "vless"},
        {"tag": "direct", "protocol": "freedom"},
      ],
      "routing": {"rules": [{"type": "field", "outboundTag": "direct"}]},
    }
    """
    parsed = json.loads(importer.parse(jsonc))
    assert parsed["nodes"][0]["label"] == "proxy-a"
    assert len(parsed["nodes"][0]["config"]["outbounds"]) == 2

    split = json.loads(importer.parse("vless://id@example.com:443?type=splithttp&security=tls&insecure=1#Split"))
    stream = split["nodes"][0]["config"]["streamSettings"]
    assert stream["network"] == "xhttp"
    assert stream["tlsSettings"]["allowInsecure"] is True
