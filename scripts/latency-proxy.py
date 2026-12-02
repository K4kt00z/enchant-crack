#!/usr/bin/env python3
"""TCP proxy that delays traffic by a fixed time in each direction, to simulate a laggy server.

Usage: scripts/latency-proxy.py <listen port> <target port> <one-way delay in ms>
Example: scripts/latency-proxy.py 25566 25565 150   (300 ms round trip to a server on 25565)
Byte order is preserved; only timing changes.
"""
import asyncio
import sys
import time


async def pipe(reader, writer, delay):
    queue = asyncio.Queue()

    async def sender():
        while True:
            stamp, data = await queue.get()
            if data is None:
                writer.close()
                return
            wait = stamp + delay - time.monotonic()
            if wait > 0:
                await asyncio.sleep(wait)
            writer.write(data)
            await writer.drain()

    task = asyncio.create_task(sender())
    try:
        while True:
            data = await reader.read(65536)
            if not data:
                break
            await queue.put((time.monotonic(), data))
    except ConnectionError:
        pass
    finally:
        await queue.put((time.monotonic(), None))
        await task


async def handle(client_reader, client_writer, target_port, delay):
    try:
        server_reader, server_writer = await asyncio.open_connection("127.0.0.1", target_port)
    except OSError:
        client_writer.close()
        return
    await asyncio.gather(pipe(client_reader, server_writer, delay), pipe(server_reader, client_writer, delay))


async def main():
    listen_port, target_port, delay_ms = int(sys.argv[1]), int(sys.argv[2]), int(sys.argv[3])
    server = await asyncio.start_server(
        lambda r, w: handle(r, w, target_port, delay_ms / 1000), "127.0.0.1", listen_port)
    print(f"latency proxy: 127.0.0.1:{listen_port} -> 127.0.0.1:{target_port}, {delay_ms} ms each way", flush=True)
    async with server:
        await server.serve_forever()


if __name__ == "__main__":
    asyncio.run(main())
