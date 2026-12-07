"""Loopback-only Android adapter for Flowseal/tg-ws-proxy v1.12.0 (MIT)."""
import asyncio
import threading
from . import tg_ws_proxy as bridge
from .config import proxy_config

_thread = None
_loop = None
_stop = None


def start(port, secret):
    global _thread, _loop, _stop
    stop()
    ready = threading.Event()
    started = []
    proxy_config.host = "127.0.0.1"
    proxy_config.port = port
    proxy_config.secret = secret
    proxy_config.fallback_cfproxy = False
    proxy_config.pool_size = 0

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


def stop():
    global _thread, _loop, _stop
    if _thread and _thread.is_alive():
        if _loop and not _loop.is_closed() and _stop:
            _loop.call_soon_threadsafe(_stop.set)
        _thread.join(10)
        if _thread.is_alive():
            raise RuntimeError("Local WebSocket bridge is still stopping")
    _thread = _loop = _stop = None
