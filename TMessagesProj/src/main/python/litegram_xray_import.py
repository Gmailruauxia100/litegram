"""Read Xray JSON, node links and plain/base64 HTTPS subscription bodies."""
import base64
import json
from urllib.parse import parse_qs, unquote, urlsplit

LIMIT = 2 * 1024 * 1024


def strip_jsonc(text):
    out = []
    i = 0
    n = len(text)
    in_str = False
    escape = False
    while i < n:
        ch = text[i]
        if in_str:
            out.append(ch)
            if escape:
                escape = False
            elif ch == "\\":
                escape = True
            elif ch == '"':
                in_str = False
            i += 1
        elif ch == '"':
            in_str = True
            out.append(ch)
            i += 1
        elif ch == "/" and i + 1 < n and text[i + 1] == "/":
            i += 2
            while i < n and text[i] not in ("\n", "\r"):
                i += 1
        elif ch == "/" and i + 1 < n and text[i + 1] == "*":
            i += 2
            while i + 1 < n and not (text[i] == "*" and text[i + 1] == "/"):
                i += 1
            i += 2
        else:
            out.append(ch)
            i += 1
    cleaned = "".join(out)
    # Remove trailing commas before } or ] outside strings.
    final = []
    i = 0
    n = len(cleaned)
    in_str = False
    escape = False
    while i < n:
        ch = cleaned[i]
        if in_str:
            final.append(ch)
            if escape:
                escape = False
            elif ch == "\\":
                escape = True
            elif ch == '"':
                in_str = False
            i += 1
        elif ch == '"':
            in_str = True
            final.append(ch)
            i += 1
        elif ch == ",":
            j = i + 1
            while j < n and cleaned[j].isspace():
                j += 1
            if j < n and cleaned[j] in ("}", "]"):
                i += 1
                continue
            final.append(ch)
            i += 1
        else:
            final.append(ch)
            i += 1
    return "".join(final)


def unbase64(value):
    data = "".join(value.split()).replace("-", "+").replace("_", "/")
    return base64.b64decode(data + "=" * (-len(data) % 4), validate=True).decode("utf-8")


def stream_settings(q):
    network = q.get("type", "tcp")
    if network == "splithttp":
        network = "xhttp"
    security = q.get("security", "none")
    stream = {"network": network, "security": security}
    if network in ("ws", "xhttp", "httpupgrade"):
        settings = {"path": q.get("path", "/")}
        if q.get("host"):
            settings["host"] = q["host"]
        if network == "xhttp":
            if q.get("mode"):
                settings["mode"] = q["mode"]
            if q.get("extra"):
                try:
                    settings["extra"] = json.loads(q["extra"])
                except ValueError:
                    pass
        stream[network + "Settings"] = settings
    elif network == "grpc":
        stream["grpcSettings"] = {"serviceName": q.get("serviceName", ""), "multiMode": q.get("mode") == "multi"}
        if q.get("authority"):
            stream["grpcSettings"]["authority"] = q["authority"]
    elif network in ("tcp", "raw"):
        if q.get("headerType", "none") != "none":
            raise ValueError("Unsupported TCP header")
    else:
        raise ValueError("Unsupported transport")
    if security in ("tls", "reality"):
        opts = {dst: q[k] for k, dst in (("sni", "serverName"), ("fp", "fingerprint")) if q.get(k)}
        if security == "reality":
            opts.update(publicKey=q["pbk"], shortId=q.get("sid", ""), spiderX=q.get("spx", ""))
            if q.get("pqv"):
                opts["mldsa65Verify"] = q["pqv"]
        else:
            if q.get("alpn"):
                opts["alpn"] = q["alpn"].split(",")
            if q.get("allowInsecure") in ("1", "true", "True") or q.get("insecure") in ("1", "true", "True"):
                opts["allowInsecure"] = True
        stream[security + "Settings"] = opts
    elif security != "none":
        raise ValueError("Unsupported security")
    return stream


def node(link):
    uri = urlsplit(link)
    q = {k: v[-1] for k, v in parse_qs(uri.query, keep_blank_values=True).items()}
    protocol = uri.scheme.lower()
    label = unquote(uri.fragment)
    if protocol == "vmess":
        obj = json.loads(unbase64(uri.netloc + uri.path))
        host, port = obj["add"], int(obj["port"])
        label = obj.get("ps") or label
        q = dict(type=obj.get("net") or "tcp", security=obj.get("tls") or "none",
                 sni=obj.get("sni") or obj.get("host") or "", host=obj.get("host") or "",
                 path=obj.get("path") or "/", serviceName=obj.get("path") or "",
                 fp=obj.get("fp") or "", alpn=obj.get("alpn") or "")
        users = [{"id": obj["id"], "alterId": int(obj.get("aid") or 0), "security": obj.get("scy") or "auto"}]
    elif protocol in ("trojan", "vless", "ss"):
        if protocol == "ss" and uri.username is None:
            uri = urlsplit("ss://" + unbase64(uri.netloc + uri.path))
        host, port = uri.hostname, uri.port
        credential = unquote(uri.username or "")
        if not credential:
            raise ValueError("Missing credential")
        if protocol == "vless":
            users = [{"id": credential, "encryption": q.get("encryption", "none"), "flow": q.get("flow", "")}]
        elif protocol == "trojan":
            q.setdefault("security", "tls")
    else:
        raise ValueError("Unsupported scheme")
    if not host or not port or not 1 <= port <= 65535:
        raise ValueError("Invalid address")
    server = {"address": host, "port": port}
    if protocol in ("vless", "vmess"):
        server["users"] = users
        settings = {"vnext": [server]}
    else:
        if protocol == "ss":
            if q.get("plugin"):
                raise ValueError("Unsupported SIP003 plugin")
            if uri.password is None:
                method, password = unbase64(credential).split(":", 1)
            else:
                method, password = credential, unquote(uri.password)
            server.update(method=method, password=password)
            protocol = "shadowsocks"
        else:
            server["password"] = credential
        settings = {"servers": [server]}
    return {"label": label or host, "config": {"protocol": protocol, "settings": settings, "streamSettings": stream_settings(q)}}


def download(url, user_agent="", hwid=""):
    import requests
    from urllib.parse import urljoin
    origin = urlsplit(url).netloc.lower()
    for header in (user_agent, hwid):
        if len(header) > 256 or any(ord(c) < 32 or ord(c) > 126 for c in header):
            raise ValueError("Invalid subscription header")
    for _ in range(5):
        if urlsplit(url).scheme.lower() != "https":
            raise ValueError("HTTPS required")
        headers = {"User-Agent": user_agent or "v2rayNG/1.9.39", "Accept": "application/json, text/plain, */*"}
        if hwid and urlsplit(url).netloc.lower() == origin:
            headers["X-HWID"] = hwid
        with requests.get(url, stream=True, timeout=(8, 15), allow_redirects=False,
                          headers=headers) as response:
            if response.is_redirect:
                url = urljoin(url, response.headers["Location"])
                continue
            response.raise_for_status()
            chunks = bytearray()
            for chunk in response.iter_content(16384):
                chunks.extend(chunk)
                if len(chunks) > LIMIT:
                    raise ValueError("Subscription too large")
            return chunks.decode("utf-8-sig")
    raise ValueError("Too many redirects")


def parse(text, user_agent="", hwid=""):
    text = text.strip().lstrip("\ufeff")
    if text.startswith("https://") and len(text.splitlines()) == 1:
        text = download(text, user_agent, hwid).strip()
    if not text or len(text) > LIMIT:
        raise ValueError("Invalid input size")
    if not text.startswith(("{", "[", "/")) and "://" not in text:
        text = unbase64(text).strip()
    skipped = 0
    nodes = []
    json_candidate = strip_jsonc(text).lstrip()
    if json_candidate.startswith(("{", "[")):
        parsed = json.loads(json_candidate)
        for obj in parsed if isinstance(parsed, list) else [parsed]:
            if isinstance(obj, dict) and (obj.get("outbounds") or obj.get("protocol")):
                fallback_tag = None
                outbounds = obj.get("outbounds")
                if isinstance(outbounds, list) and outbounds and isinstance(outbounds[0], dict):
                    fallback_tag = outbounds[0].get("tag")
                nodes.append({"label": str(obj.get("remarks") or obj.get("tag") or fallback_tag or obj.get("protocol") or "Xray"), "config": obj})
            else:
                skipped += 1
    else:
        for line in text.splitlines():
            if not line.strip() or line.lstrip().startswith("#"):
                continue
            try:
                nodes.append(node(line.strip()))
            except (ValueError, KeyError, TypeError):
                skipped += 1
    if not nodes or len(nodes) > 2048:
        raise ValueError("Invalid node list")
    return json.dumps({"nodes": nodes, "skipped": skipped})
