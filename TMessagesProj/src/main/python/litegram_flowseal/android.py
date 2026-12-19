"""Loopback-only Android adapter for Flowseal/tg-ws-proxy v1.12.0 (MIT)."""
import asyncio
import json
import threading
from . import config as _config_mod
from . import tg_ws_proxy as bridge
from .bridge import reset_tcp_backoff
from .cf_websocket import reset_cf_timeouts
from .config import coerce_domain_list, parse_dc_ip_list, proxy_config
from .pool import cf_worker_pool, ws_pool
from .stats import stats

_thread = None
_loop = None
_stop = None
_DEFAULT_DC_IPS = {2: "149.154.167.220", 4: "149.154.167.220"}


def _apply_options(options_json):
    opts = {}
    if options_json:
        try:
            parsed = json.loads(options_json)
            if isinstance(parsed, dict):
                opts = parsed
        except ValueError:
            pass
    proxy_config.fallback_cfproxy = bool(opts.get("fallback_cfproxy", True))
    proxy_config.cfproxy_h2_media = bool(opts.get("cfproxy_h2_media", True))
    try:
        pool_size = int(opts.get("pool_size", 2))
    except (TypeError, ValueError):
        pool_size = 2
    proxy_config.pool_size = max(0, min(8, pool_size))
    proxy_config.disable_secure = bool(opts.get("disable_secure", False))
    proxy_config.fake_tls_domain = str(opts.get("fake_tls_domain", "") or "").strip()
    proxy_config.cfproxy_user_domains = coerce_domain_list(opts.get("cfproxy_user_domains", []))
    proxy_config.cfproxy_worker_domains = coerce_domain_list(opts.get("cfproxy_worker_domains", []))

    dc_raw = opts.get("dc_redirects", "")
    if isinstance(dc_raw, str) and dc_raw.strip():
        items = [s.strip() for s in dc_raw.replace(",", " ").replace(";", " ").split() if s.strip()]
        try:
            proxy_config.dc_redirects = parse_dc_ip_list(items)
        except ValueError:
            proxy_config.dc_redirects = dict(_DEFAULT_DC_IPS)
    elif isinstance(dc_raw, dict) and dc_raw:
        proxy_config.dc_redirects = {int(k): str(v) for k, v in dc_raw.items()}
    else:
        proxy_config.dc_redirects = dict(_DEFAULT_DC_IPS)


def start(port, secret, options_json=None):
    global _thread, _loop, _stop
    stop()
    _config_mod._refresh_stop.clear()
    ready = threading.Event()
    started = []
    proxy_config.host = "127.0.0.1"
    proxy_config.port = port
    proxy_config.secret = secret
    _apply_options(options_json)

    async def serve():
        global _loop, _stop
        _loop = asyncio.get_running_loop()
        _stop = asyncio.Event()
        task = asyncio.create_task(bridge._run(_stop))
        try:
            while not task.done() and bridge._server_instance is None:
                await asyncio.sleep(.025)
            started.append(not task.done())
            ready.set()
            await task
        finally:
            ready.set()

    def run():
        try:
            asyncio.run(serve())
        finally:
            ready.set()

    _thread = threading.Thread(target=run, daemon=True, name="LitegramFlowseal")
    _thread.start()
    if not ready.wait(8) or started != [True]:
        stop()
        raise RuntimeError("Local WebSocket bridge failed to listen")


def is_running():
    return bool(_thread and _thread.is_alive() and bridge._server_instance is not None)


def reset_network():
    if _loop and not _loop.is_closed():
        def _reset():
            reset_tcp_backoff()
            reset_cf_timeouts()
            ws_pool.clear_backoff()
            cf_worker_pool.clear_backoff()
            if proxy_config.pool_size > 0:
                asyncio.create_task(ws_pool.warmup())
                asyncio.create_task(cf_worker_pool.warmup())
        try:
            _loop.call_soon_threadsafe(_reset)
        except RuntimeError:
            pass


def status_json():
    return json.dumps({
        "running": is_running(),
        "port": proxy_config.port,
        "pool_size": proxy_config.pool_size,
        "fallback_cfproxy": proxy_config.fallback_cfproxy,
        "h2_enabled": proxy_config.h2_enabled,
        "connections_active": stats.connections_active,
        "connections_total": stats.connections_total,
        "connections_ws": stats.connections_ws,
        "connections_cfproxy": stats.connections_cfproxy,
        "connections_h2": stats.connections_h2,
        "connections_fronting": stats.connections_fronting,
        "bytes_up": stats.bytes_up,
        "bytes_down": stats.bytes_down,
        "ws_errors": stats.ws_errors,
    })


def stop():
    global _thread, _loop, _stop
    _config_mod._refresh_stop.set()
    if _thread and _thread.is_alive():
        if _loop and not _loop.is_closed() and _stop:
            _loop.call_soon_threadsafe(_stop.set)
        _thread.join(10)
        if _thread.is_alive():
            raise RuntimeError("Local WebSocket bridge is still stopping")
    _thread = _loop = _stop = None
