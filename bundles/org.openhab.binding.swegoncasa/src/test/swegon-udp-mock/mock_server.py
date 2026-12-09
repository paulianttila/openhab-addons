#!/usr/bin/env python3
"""Self-contained Swegon Casa RS-485-over-UDP Mock Server for openHAB testing.

Zero external dependencies — uses Python 3 standard library only.
"""

from __future__ import annotations

import argparse
import asyncio
import json
import logging
import time
import urllib.parse
from typing import Any

from protocol import (
    ADDR_SLAVE_MAX,
    ADDR_SLAVE_MIN,
    ADDR_UNIT,
    CTRL_REQUEST,
    CTRL_RESPONSE,
    MSG_BEACON,
    MSG_POLL_STATUS,
    MSG_POLL_TEMPS,
    MSG_TOKEN_GRANT,
    ParsedFrame,
    build_beacon,
    build_poll_request,
    build_token_grant,
    extract_frames,
)
from unit_model import VirtualSwegonUnit

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s [%(levelname)s] %(name)s: %(message)s",
)
LOGGER = logging.getLogger("swegon.mock")

SLAVE_EXPIRE_SECONDS = 8.0


class _UdpHandler(asyncio.DatagramProtocol):
    def __init__(self, server: SwegonUdpMockServer) -> None:
        self._server = server

    def datagram_received(self, data: bytes, addr: tuple[str, int]) -> None:
        self._server.on_udp_received(data, addr)


class SwegonUdpMockServer:
    def __init__(
        self,
        target_host: str,
        target_port: int,
        local_host: str,
        local_port: int,
        http_host: str,
        http_port: int,
        cycle_ms: int,
        with_modbus_gw: bool,
        model: str,
    ) -> None:
        self.target_addr = (target_host, target_port)
        self.local_addr = (local_host, local_port)
        self.http_host = http_host
        self.http_port = http_port
        self.cycle_seconds = max(0.1, cycle_ms / 1000.0)
        self.modbus_gw_enabled = with_modbus_gw
        self.modbus_gw_next_poll = MSG_POLL_TEMPS
        self.unit = VirtualSwegonUnit(model=model)

        self.paused = False
        self.corrupt_crc = False
        self.drop_tokens_until: float = 0.0

        self.slaves: dict[int, float] = {}  # addr -> last_seen monotonic
        self._config_idx = 0
        self._udp_transport: asyncio.DatagramTransport | None = None
        self._http_server: asyncio.AbstractServer | None = None
        self._bus_task: asyncio.Task[None] | None = None
        self._tx_count = 0
        self._rx_count = 0

    async def start(self) -> None:
        loop = asyncio.get_running_loop()
        self._udp_transport, _ = await loop.create_datagram_endpoint(
            lambda: _UdpHandler(self),
            local_addr=self.local_addr,
        )
        self._http_server = await asyncio.start_server(self._handle_http, self.http_host, self.http_port)
        self._bus_task = asyncio.create_task(self._bus_loop())

        sock_addr = self._udp_transport.get_extra_info("sockname")
        LOGGER.info(
            "Swegon Casa UDP mock started: UDP %s -> %s:%d | HTTP http://%s:%d | cycle=%dms | modbus_gw=%s",
            sock_addr,
            self.target_addr[0],
            self.target_addr[1],
            self.http_host,
            self.http_port,
            int(self.cycle_seconds * 1000),
            self.modbus_gw_enabled,
        )

    async def stop(self) -> None:
        if self._bus_task:
            self._bus_task.cancel()
            try:
                await self._bus_task
            except asyncio.CancelledError:
                pass
        if self._udp_transport:
            self._udp_transport.close()
        if self._http_server:
            self._http_server.close()
            await self._http_server.wait_closed()

    def _send_udp(self, frame: bytes) -> None:
        if self._udp_transport is None or self.paused:
            return
        if self.corrupt_crc and len(frame) >= 2:
            corrupted = bytearray(frame)
            corrupted[-1] ^= 0xFF
            frame = bytes(corrupted)
        self._udp_transport.sendto(frame, self.target_addr)
        self._tx_count += 1

    def _next_free_addr(self) -> int:
        used = set(self.slaves.keys())
        if self.modbus_gw_enabled:
            used.add(0x01)
        for addr in range(ADDR_SLAVE_MIN, ADDR_SLAVE_MAX + 1):
            if addr not in used:
                return addr
        return ADDR_SLAVE_MAX

    def _prune_stale_slaves(self, now: float) -> None:
        stale = [addr for addr, last in self.slaves.items() if (now - last) > SLAVE_EXPIRE_SECONDS]
        for addr in stale:
            LOGGER.info("Slave 0x%02X expired (no response for %.1fs)", addr, SLAVE_EXPIRE_SECONDS)
            del self.slaves[addr]

    async def _bus_loop(self) -> None:
        slot = self.cycle_seconds / 6.0
        while True:
            self.unit.tick()
            now = time.monotonic()
            self._prune_stale_slaves(now)

            if not self.paused:
                # Slot 0: 0x73 live status
                self._send_udp(self.unit.encode_msg73())
                await asyncio.sleep(slot)

                # Slot 1: 0x71 live telemetry
                self._send_udp(self.unit.encode_msg71())
                await asyncio.sleep(slot)

                # Slot 2: rotating config/info broadcast
                cfg_frames = self.unit.encode_rotating_config_frames()
                self._send_udp(cfg_frames[self._config_idx % len(cfg_frames)])
                self._config_idx = (self._config_idx + 1) % len(cfg_frames)
                await asyncio.sleep(slot)

                # Slot 3: 0xAA discovery beacon
                self._send_udp(build_beacon(self._next_free_addr()))
                await asyncio.sleep(slot)

                # Slot 4: 0xA0 token grants (virtual Modbus GW + registered external slaves)
                if now >= self.drop_tokens_until:
                    if self.modbus_gw_enabled:
                        self._emit_virtual_modbus_gw_slot()
                    for addr in sorted(list(self.slaves.keys())):
                        self._send_udp(build_token_grant(addr))
                await asyncio.sleep(slot * 2.0)
            else:
                await asyncio.sleep(0.25)

    def _emit_virtual_modbus_gw_slot(self) -> None:
        poll_type = self.modbus_gw_next_poll
        self.modbus_gw_next_poll = MSG_POLL_STATUS if poll_type == MSG_POLL_TEMPS else MSG_POLL_TEMPS
        self._send_udp(build_token_grant(0x01))
        self._send_udp(build_poll_request(0x01, poll_type))
        if poll_type == MSG_POLL_TEMPS:
            self._send_udp(self.unit.encode_msg10_response(0x01))
        else:
            self._send_udp(self.unit.encode_msg11_response(0x01))

    def on_udp_received(self, data: bytes, addr: tuple[str, int]) -> None:
        self._rx_count += 1
        for frame in extract_frames(data):
            self._handle_slave_frame(frame)

    def _handle_slave_frame(self, frame: ParsedFrame) -> None:
        if frame.dst != ADDR_UNIT:
            return
        now = time.monotonic()

        # 0xAA address claim
        if frame.ctrl == CTRL_RESPONSE and frame.msg_type == MSG_BEACON and len(frame.payload) >= 1:
            claimed = frame.payload[0]
            if ADDR_SLAVE_MIN <= claimed <= ADDR_SLAVE_MAX:
                self.slaves[claimed] = now
                LOGGER.info("Registered slave 0x%02X via 0xAA claim", claimed)
            return

        # 0xA0 token release
        if frame.ctrl == CTRL_RESPONSE and frame.msg_type == MSG_TOKEN_GRANT:
            if frame.src in self.slaves:
                self.slaves[frame.src] = now
            return

        # 0x10 / 0x11 active poll request
        if frame.ctrl == CTRL_REQUEST and frame.msg_type == MSG_POLL_TEMPS:
            self.slaves[frame.src] = now
            self._send_udp(self.unit.encode_msg10_response(frame.src))
            LOGGER.debug("Replied 0x10 temps to slave 0x%02X", frame.src)
            return

        if frame.ctrl == CTRL_REQUEST and frame.msg_type == MSG_POLL_STATUS:
            self.slaves[frame.src] = now
            self._send_udp(self.unit.encode_msg11_response(frame.src))
            LOGGER.debug("Replied 0x11 status to slave 0x%02X", frame.src)
            return

        # Write commands (0x20, 0x30, 0x54)
        if frame.ctrl == CTRL_REQUEST:
            self.slaves[frame.src] = now
            ack = self.unit.handle_write_command(frame)
            if ack is not None:
                self._send_udp(ack)
                LOGGER.info(
                    "Applied write 0x%02X from slave 0x%02X (flag=0x%02X) -> mode=%d fan=%d",
                    frame.msg_type,
                    frame.src,
                    frame.flag,
                    self.unit.operating_mode,
                    self.unit.fan_speed,
                )

    # ---- HTTP Admin / Fault-Injection API ----

    async def _handle_http(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
        try:
            request_line = await asyncio.wait_for(reader.readline(), timeout=5.0)
            if not request_line:
                return
            parts = request_line.decode("ascii", errors="ignore").strip().split()
            if len(parts) < 2:
                return
            method, raw_path = parts[0], parts[1]
            # Drain headers
            while True:
                line = await reader.readline()
                if not line or line == b"\r\n":
                    break

            path = urllib.parse.urlparse(raw_path).path
            status, body = self._dispatch_http(method, path)
            payload = json.dumps(body, indent=2).encode("utf-8")
            response = (
                f"HTTP/1.1 {status}\r\n"
                f"Content-Type: application/json\r\n"
                f"Content-Length: {len(payload)}\r\n"
                f"Connection: close\r\n\r\n"
            ).encode("ascii") + payload
            writer.write(response)
            await writer.drain()
        except Exception as exc:
            LOGGER.debug("HTTP error: %s", exc)
        finally:
            writer.close()

    def _dispatch_http(self, method: str, path: str) -> tuple[str, dict[str, Any]]:
        if method == "GET" and path == "/_mock/state":
            return "200 OK", {
                "unit": self.unit.to_dict(),
                "bus": {
                    "target": f"{self.target_addr[0]}:{self.target_addr[1]}",
                    "registeredSlaves": [f"0x{a:02X}" for a in sorted(self.slaves.keys())],
                    "nextFreeAddr": f"0x{self._next_free_addr():02X}",
                    "modbusGwEnabled": self.modbus_gw_enabled,
                    "paused": self.paused,
                    "corruptCrc": self.corrupt_crc,
                    "txFrames": self._tx_count,
                    "rxPackets": self._rx_count,
                },
            }

        if method != "POST":
            return "404 Not Found", {"error": f"Unknown route: {method} {path}"}

        segs = [s for s in path.split("/") if s]
        if len(segs) >= 3 and segs[0] == "_mock":
            action = segs[1]

            if action == "temp" and len(segs) == 4:
                try:
                    val = float(segs[3])
                except ValueError:
                    return "400 Bad Request", {"error": "Invalid temperature value"}
                if self.unit.set_temp(segs[2], val):
                    return "200 OK", {"sensor": segs[2], "value": val}
                return "400 Bad Request", {"error": f"Unknown sensor '{segs[2]}'"}

            if action == "mode" and len(segs) == 3:
                mode_map = {"away": 0, "home": 1, "boost": 2, "0": 0, "1": 1, "2": 2}
                m = mode_map.get(segs[2].lower())
                if m is None:
                    return "400 Bad Request", {"error": "Expected away, home, or boost"}
                self.unit.set_operating_mode(m)
                return "200 OK", {"operatingMode": m, "fanSpeed": self.unit.fan_speed}

            if action == "fanspeed" and len(segs) == 3:
                try:
                    spd = int(segs[2])
                except ValueError:
                    return "400 Bad Request", {"error": "Expected integer 1-5"}
                if not 1 <= spd <= 5:
                    return "400 Bad Request", {"error": "Expected integer 1-5"}
                self.unit.set_fan_speed(spd)
                return "200 OK", {"fanSpeed": spd}

            if action == "alarm" and len(segs) == 4:
                enabled = segs[3].lower() in {"on", "true", "1"}
                if self.unit.set_alarm_flag(segs[2], enabled):
                    return "200 OK", {"alarm": segs[2], "enabled": enabled}
                return "400 Bad Request", {"error": f"Unknown alarm '{segs[2]}'"}

            if action == "status" and len(segs) == 4:
                enabled = segs[3].lower() in {"on", "true", "1"}
                if self.unit.set_status_flag(segs[2], enabled):
                    return "200 OK", {"status": segs[2], "enabled": enabled}
                return "400 Bad Request", {"error": f"Unknown status '{segs[2]}'"}

            if action == "modbus-gw" and len(segs) == 3:
                self.modbus_gw_enabled = segs[2].lower() in {"on", "true", "1"}
                LOGGER.info("Virtual Modbus gateway -> %s", self.modbus_gw_enabled)
                return "200 OK", {"modbusGwEnabled": self.modbus_gw_enabled}

            if action == "drop-tokens" and len(segs) == 3:
                try:
                    secs = float(segs[2])
                except ValueError:
                    return "400 Bad Request", {"error": "Expected seconds"}
                self.drop_tokens_until = time.monotonic() + secs
                LOGGER.info("Dropping 0xA0 tokens for %.1fs", secs)
                return "200 OK", {"dropTokensSeconds": secs}

            if action == "pause" and len(segs) == 3:
                self.paused = segs[2].lower() in {"on", "true", "1"}
                LOGGER.info("Bus paused -> %s", self.paused)
                return "200 OK", {"paused": self.paused}

            if action == "corrupt-crc" and len(segs) == 3:
                self.corrupt_crc = segs[2].lower() in {"on", "true", "1"}
                LOGGER.info("Corrupt CRC mode -> %s", self.corrupt_crc)
                return "200 OK", {"corruptCrc": self.corrupt_crc}

        return "404 Not Found", {"error": f"Unknown route: {method} {path}"}


async def _amain(args: argparse.Namespace) -> None:
    server = SwegonUdpMockServer(
        target_host=args.target_host,
        target_port=args.target_port,
        local_host=args.local_host,
        local_port=args.local_port,
        http_host=args.http_host,
        http_port=args.http_port,
        cycle_ms=args.cycle_ms,
        with_modbus_gw=args.with_modbus_gw,
        model=args.model,
    )
    await server.start()
    try:
        while True:
            await asyncio.sleep(3600)
    except (asyncio.CancelledError, KeyboardInterrupt):
        pass
    finally:
        await server.stop()


def main() -> None:
    parser = argparse.ArgumentParser(description="Swegon Casa RS-485-over-UDP Mock Server")
    parser.add_argument("--target-host", default="127.0.0.1", help="Target host for outgoing UDP frames (openHAB)")
    parser.add_argument("--target-port", type=int, default=9999, help="Target UDP port (openHAB swegoncasa:udp port)")
    parser.add_argument("--local-host", default="127.0.0.1", help="Local bind host for mock UDP socket")
    parser.add_argument("--local-port", type=int, default=9998, help="Local bind UDP port for receiving slave replies")
    parser.add_argument("--http-host", default="127.0.0.1", help="HTTP admin API bind host")
    parser.add_argument("--http-port", type=int, default=8089, help="HTTP admin API port")
    parser.add_argument("--cycle-ms", type=int, default=750, help="Simulated RS-485 bus cycle period in ms")
    parser.add_argument("--with-modbus-gw", action="store_true", help="Simulate a Modbus gateway polling 0x10/0x11 at 0x01")
    parser.add_argument("--model", default="W100 EC", help="Simulated Swegon Casa unit model string")
    args = parser.parse_args()
    try:
        asyncio.run(_amain(args))
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
