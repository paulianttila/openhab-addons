"""Pure-Python Swegon Casa RS-485 protocol codecs, CRC-16/CCITT-FALSE, and frame builders.

Zero external dependencies — Python 3 standard library only.
"""

from __future__ import annotations

import struct
from dataclasses import dataclass

SYNC_BYTE_1 = 0xCC
SYNC_BYTE_2 = 0x64
FRAME_SYNC = bytes([SYNC_BYTE_1, SYNC_BYTE_2])

CTRL_REQUEST = 0x45
CTRL_RESPONSE = 0x85

ADDR_UNIT = 0x0A
ADDR_BROADCAST = 0xFD
ADDR_SLAVE_MIN = 0x01
ADDR_SLAVE_MAX = 0x09

BANK_USER = 0x00
BANK_CONFIG = 0x01
BANK_FACTORY = 0x02

FLAG_NONE = 0x00
FLAG_OPERATING_MODE = 0x01
FLAG_FAN_SPEED = 0x08
FLAG_CLOCK_ALL = 0x0F
FLAG_FIREPLACE_ACTIVE = 0x10
FLAG_BROADCAST = 0xA0
FLAG_POLL = 0xFF

ACK_OK = 0x01

# Message types
MSG_POLL_TEMPS = 0x10
MSG_POLL_STATUS = 0x11
MSG_SET_MODE_FAN = 0x20
MSG_MODE_FAN = 0x21
MSG_SUPPLY_FAN_CURVE = 0x23
MSG_EXTRACT_FAN_CURVE = 0x25
MSG_SET_FIREPLACE = 0x30
MSG_BOOST_CONFIG = 0x33
MSG_CLOCK_CONFIG = 0x37
MSG_SUMMER_COOLING = 0x3D
MSG_REHEATING = 0x4D
MSG_SERVICE_CONFIG = 0x51
MSG_SET_UNIT_CLOCK = 0x54
MSG_UNIT_CLOCK = 0x55
MSG_WEEKLY_CLOCK = 0x6F
MSG_LIVE_TELEMETRY = 0x71
MSG_LIVE_STATUS = 0x73
MSG_FIRMWARE_VERSION = 0x75
MSG_PREHEATING = 0x79
MSG_TEMP_LIMITS = 0x81
MSG_SERVICE_REMINDER = 0x87
MSG_UNIT_MODEL = 0x97
MSG_TOKEN_GRANT = 0xA0
MSG_PROFILE_FAN_SPEEDS = 0xA3
MSG_BEACON = 0xAA


def crc16_ccitt_false(data: bytes) -> int:
    """Compute CRC-16/CCITT-FALSE (poly 0x1021, init 0xFFFF, no reflection, no final XOR)."""
    crc = 0xFFFF
    for byte in data:
        crc ^= byte << 8
        for _ in range(8):
            if crc & 0x8000:
                crc = ((crc << 1) ^ 0x1021) & 0xFFFF
            else:
                crc = (crc << 1) & 0xFFFF
    return crc


def build_raw_frame(ctrl: int, dst: int, src: int, msg_type: int, body: bytes) -> bytes:
    """Build a complete Swegon frame where `body` starts immediately after `TYPE`."""
    data_len = 1 + len(body)
    header_and_body = bytes([SYNC_BYTE_2, ctrl & 0xFF, dst & 0xFF, src & 0xFF, data_len & 0xFF, msg_type & 0xFF]) + body
    crc = crc16_ccitt_false(header_and_body)
    return bytes([SYNC_BYTE_1]) + header_and_body + struct.pack(">H", crc)


def build_frame(
    ctrl: int,
    dst: int,
    src: int,
    msg_type: int,
    bank: int = BANK_USER,
    flag: int = FLAG_NONE,
    payload: bytes = b"",
) -> bytes:
    """Build a standard Swegon frame with `BANK` and `FLAG` header bytes."""
    return build_raw_frame(ctrl, dst, src, msg_type, bytes([bank & 0xFF, flag & 0xFF]) + payload)


def build_broadcast(msg_type: int, payload: bytes, bank: int = BANK_CONFIG) -> bytes:
    """Build a unit broadcast frame (`0x0A -> 0xFD`, `CTRL=0x85`, `FLAG=0xA0`)."""
    return build_frame(CTRL_RESPONSE, ADDR_BROADCAST, ADDR_UNIT, msg_type, bank=bank, flag=FLAG_BROADCAST, payload=payload)


def build_beacon(next_addr: int) -> bytes:
    """Build `0xAA` discovery beacon (`0A -> FD`, body `00 00 <next_addr> 0A`)."""
    return build_frame(CTRL_REQUEST, ADDR_BROADCAST, ADDR_UNIT, MSG_BEACON, BANK_USER, FLAG_NONE, bytes([next_addr & 0xFF, ADDR_UNIT]))


def build_token_grant(dst_addr: int) -> bytes:
    """Build `0xA0` token grant (`0A -> <dst_addr>`, body `00 00`)."""
    return build_frame(CTRL_REQUEST, dst_addr, ADDR_UNIT, MSG_TOKEN_GRANT, BANK_USER, FLAG_NONE, b"")


def build_poll_request(src_addr: int, msg_type: int) -> bytes:
    """Build `0x10` or `0x11` poll request (`<src_addr> -> 0A`, `BANK=0x00, FLAG=0xFF`)."""
    return build_frame(CTRL_REQUEST, ADDR_UNIT, src_addr, msg_type, BANK_USER, FLAG_POLL, b"")


@dataclass(frozen=True)
class ParsedFrame:
    ctrl: int
    dst: int
    src: int
    data_len: int
    msg_type: int
    bank: int
    flag: int
    payload: bytes


def extract_frames(data: bytes) -> list[ParsedFrame]:
    """Extract all CRC-verified Swegon frames from a raw UDP datagram."""
    frames: list[ParsedFrame] = []
    pos = 0
    total = len(data)
    while pos < total:
        sync_pos = data.find(FRAME_SYNC, pos)
        if sync_pos < 0 or sync_pos + 8 > total:
            break
        data_len = data[sync_pos + 5]
        frame_len = 6 + data_len + 2
        if data_len < 3 or sync_pos + frame_len > total:
            pos = sync_pos + 1
            continue
        crc_input = data[sync_pos + 1 : sync_pos + frame_len - 2]
        expected_crc = struct.unpack(">H", data[sync_pos + frame_len - 2 : sync_pos + frame_len])[0]
        if crc16_ccitt_false(crc_input) != expected_crc:
            pos = sync_pos + 1
            continue
        frames.append(
            ParsedFrame(
                ctrl=data[sync_pos + 2],
                dst=data[sync_pos + 3],
                src=data[sync_pos + 4],
                data_len=data_len,
                msg_type=data[sync_pos + 6],
                bank=data[sync_pos + 7],
                flag=data[sync_pos + 8],
                payload=data[sync_pos + 9 : sync_pos + frame_len - 2],
            )
        )
        pos = sync_pos + frame_len
    return frames
