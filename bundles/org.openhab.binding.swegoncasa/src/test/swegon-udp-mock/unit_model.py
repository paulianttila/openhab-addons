"""Virtual Swegon Casa W100 EC ventilation unit state model and frame encoders."""

from __future__ import annotations

import datetime
import math
import struct
import time
from dataclasses import dataclass, field
from typing import Any

from protocol import (
    ACK_OK,
    ADDR_UNIT,
    BANK_CONFIG,
    BANK_FACTORY,
    BANK_USER,
    CTRL_RESPONSE,
    FLAG_FIREPLACE_ACTIVE,
    MSG_BOOST_CONFIG,
    MSG_CLOCK_CONFIG,
    MSG_EXTRACT_FAN_CURVE,
    MSG_FIRMWARE_VERSION,
    MSG_LIVE_STATUS,
    MSG_LIVE_TELEMETRY,
    MSG_MODE_FAN,
    MSG_POLL_STATUS,
    MSG_POLL_TEMPS,
    MSG_PREHEATING,
    MSG_PROFILE_FAN_SPEEDS,
    MSG_REHEATING,
    MSG_SERVICE_CONFIG,
    MSG_SERVICE_REMINDER,
    MSG_SET_FIREPLACE,
    MSG_SET_MODE_FAN,
    MSG_SET_UNIT_CLOCK,
    MSG_SUMMER_COOLING,
    MSG_SUPPLY_FAN_CURVE,
    MSG_TEMP_LIMITS,
    MSG_UNIT_CLOCK,
    MSG_UNIT_MODEL,
    MSG_WEEKLY_CLOCK,
    ParsedFrame,
    build_broadcast,
    build_frame,
    build_raw_frame,
)

STATUS_FLAGS_BYTE0 = {
    "heating": 0x01,
    "cooling": 0x02,
    "bypass": 0x04,
    "freeze_protection": 0x08,
    "preheating": 0x10,
    "chilling": 0x20,
    "preheater_overheat": 0x40,
    "reheating": 0x80,
}

STATUS_FLAGS_BYTE1 = {
    "fireplace": 0x01,
    "underpressure_compensation": 0x02,
    "external_boost": 0x04,
    "humidity_boost": 0x08,
    "co2_boost": 0x10,
    "defrosting": 0x20,
    "defrost_starter_mode": 0x40,
    "tf_stop": 0x80,
}

STATUS_FLAGS_BYTE3 = {
    "external_boost_function": 0x04,
    "external_fireplace_function": 0x08,
    "filter_guard": 0x10,
    "ir_freeze_protection": 0x20,
    "emergency_stop": 0x80,
}

ALARM_FLAGS_BYTE7 = {
    "reheating_freezing": 0x01,
    "reheating_overheat": 0x02,
    "ir_sensor_failure": 0x04,
    "supply_fan_failure": 0x08,
    "extract_fan_failure": 0x10,
    "temperature_deviation_failure": 0x20,
}

ALARM_FLAGS_BYTE8 = {
    "efficiency": 0x01,
    "filter_guard": 0x02,
    "service_reminder": 0x04,
    "temp_failure": 0x08,
}


def _clamp_i8(val: float) -> int:
    return max(-128, min(127, int(round(val))))


def _clamp_u8(val: float) -> int:
    return max(0, min(255, int(round(val))))


@dataclass
class VirtualSwegonUnit:
    model: str = "W100 EC"
    rc_version: tuple[int, int] = (1, 41)
    fst_version: tuple[int, int] = (1, 69)

    # Operating state
    operating_mode: int = 1  # 0=AWAY, 1=HOME, 2=BOOST
    unit_state: int = 0
    display_mode: int = 0
    fan_speed: int = 3  # 1..5
    boost_timer: int = 0  # configured boost minutes
    boost_remaining_seconds: float = 0.0

    # High-resolution temperatures (°C)
    temps: dict[str, float] = field(
        default_factory=lambda: {
            "outdoor": -2.4,
            "supply": 18.6,
            "extract": 21.2,
            "supply_heated": 19.1,
            "t5": 10.3,
            "t6": 19.8,
            "t7": -4.5,
            "exhaust": 8.7,
            "dcc": 100.0,
        }
    )
    co2: int = 480
    humidity: int = 42
    supply_24v: float = 28.1
    supply_5v: float = 5.4

    # Curves & profile speeds
    supply_fan_curve: list[int] = field(default_factory=lambda: [50, 58, 70, 85, 100])
    extract_fan_curve: list[int] = field(default_factory=lambda: [50, 60, 70, 85, 100])
    profile_fan_speeds: list[int] = field(default_factory=lambda: [1, 3, 5])  # away, home, boost

    # Settings
    boost_enabled: bool = True
    clock_enabled: bool = True
    weekly_clock_enabled: bool = True
    summer_cooling_setpoint: int = 21
    summer_cooling_outdoor_limit: int = 13
    summer_cooling_indoor_limit: int = 1
    reheating_setpoint: float = 17.0
    reheating_enabled: bool = True
    preheating_setpoint: int = -15
    supply_temp_min: int = 13
    supply_temp_max: int = 20
    room_temp_min: int = 18
    room_temp_max: int = 25
    afterheating_setpoint_supply: int = 18
    afterheating_setpoint_room: int = 20
    service_reminder_enabled: bool = True
    service_reminder_interval_months: int = 6
    sensor_fault_mask: int = 0xFF

    # Status & alarm sets
    status_flags: set[str] = field(default_factory=lambda: {"heating"})
    alarm_flags: set[str] = field(default_factory=set)

    # Unit clock (offset from wall clock, writable via 0x54)
    clock_offset_seconds: float = 0.0
    _last_tick: float = field(default_factory=time.monotonic)
    _start_time: float = field(default_factory=time.monotonic)
    _manual_temp_overrides: set[str] = field(default_factory=set)

    def tick(self) -> None:
        now = time.monotonic()
        dt = max(0.0, now - self._last_tick)
        self._last_tick = now

        # Countdown timed boost
        if self.boost_remaining_seconds > 0.0:
            self.boost_remaining_seconds = max(0.0, self.boost_remaining_seconds - dt)
            if self.boost_remaining_seconds == 0.0 and self.operating_mode == 2:
                self.operating_mode = 1
                self.fan_speed = self.profile_fan_speeds[1]
                self.boost_timer = 0

        # Subtle sinusoidal drift on outdoor temp unless manually overridden
        if "outdoor" not in self._manual_temp_overrides:
            elapsed = now - self._start_time
            self.temps["outdoor"] = round(-2.4 + 0.4 * math.sin(elapsed / 45.0), 1)

    @property
    def supply_fan_rpm(self) -> int:
        pct = self.supply_fan_curve[max(0, min(4, self.fan_speed - 1))]
        return int(round(pct * 24.0 / 10.0)) * 10

    @property
    def extract_fan_rpm(self) -> int:
        pct = self.extract_fan_curve[max(0, min(4, self.fan_speed - 1))]
        return int(round(pct * 25.0 / 10.0)) * 10

    @property
    def efficiency(self) -> int:
        t_out = self.temps["outdoor"]
        t_sup = self.temps["supply"]
        t_ext = self.temps["extract"]
        if abs(t_ext - t_out) < 0.1:
            return 100
        return max(0, min(100, int(round((t_sup - t_out) / (t_ext - t_out) * 100.0))))

    @property
    def boost_active(self) -> bool:
        return self.boost_remaining_seconds > 0.0

    @property
    def boost_time_remaining_minutes(self) -> int:
        return int(math.ceil(self.boost_remaining_seconds / 60.0)) if self.boost_remaining_seconds > 0 else 0

    def get_unit_datetime(self) -> datetime.datetime:
        return datetime.datetime.now() + datetime.timedelta(seconds=self.clock_offset_seconds)

    def set_operating_mode(self, mode: int, boost_minutes: int = 0) -> None:
        self.operating_mode = max(0, min(2, mode))
        self.fan_speed = self.profile_fan_speeds[self.operating_mode]
        if self.operating_mode == 2 and boost_minutes > 0:
            self.boost_timer = min(240, boost_minutes)
            self.boost_remaining_seconds = self.boost_timer * 60.0
        else:
            self.boost_timer = 0
            self.boost_remaining_seconds = 0.0

    def set_fan_speed(self, speed: int) -> None:
        self.fan_speed = max(1, min(5, speed))

    def set_fireplace(self, enabled: bool) -> None:
        if enabled:
            self.status_flags.add("fireplace")
        else:
            self.status_flags.discard("fireplace")

    def set_temp(self, sensor: str, value: float) -> bool:
        if sensor not in self.temps:
            return False
        self.temps[sensor] = round(value, 1)
        self._manual_temp_overrides.add(sensor)
        return True

    def set_status_flag(self, name: str, enabled: bool) -> bool:
        if name not in STATUS_FLAGS_BYTE0 and name not in STATUS_FLAGS_BYTE1 and name not in STATUS_FLAGS_BYTE3:
            return False
        if enabled:
            self.status_flags.add(name)
        else:
            self.status_flags.discard(name)
        return True

    def set_alarm_flag(self, name: str, enabled: bool) -> bool:
        if name not in ALARM_FLAGS_BYTE7 and name not in ALARM_FLAGS_BYTE8:
            return False
        if enabled:
            self.alarm_flags.add(name)
        else:
            self.alarm_flags.discard(name)
        return True

    # ---- Broadcast & Poll Encoders ----

    def encode_msg71(self) -> bytes:
        payload = struct.pack(
            ">bbbbbbbbBBBBBBBB",
            _clamp_i8(self.temps["outdoor"]),
            _clamp_i8(self.temps["supply"]),
            _clamp_i8(self.temps["extract"]),
            _clamp_i8(self.temps["supply_heated"]),
            _clamp_i8(self.temps["t5"]),
            _clamp_i8(self.temps["t6"]),
            _clamp_i8(self.temps["t7"]),
            _clamp_i8(self.temps["exhaust"]),
            _clamp_u8(self.co2 // 10 if self.co2 > 255 else self.co2),
            _clamp_u8(self.humidity),
            _clamp_u8(self.supply_fan_rpm // 10),
            _clamp_u8(self.extract_fan_rpm // 10),
            _clamp_u8(self.efficiency),
            0,
            0,
            0,
        )
        return build_broadcast(MSG_LIVE_TELEMETRY, payload, bank=BANK_USER)

    def encode_msg73(self) -> bytes:
        b = bytearray(21)
        for name, mask in STATUS_FLAGS_BYTE0.items():
            if name in self.status_flags:
                b[0] |= mask
        for name, mask in STATUS_FLAGS_BYTE1.items():
            if name in self.status_flags:
                b[1] |= mask
        for name, mask in STATUS_FLAGS_BYTE3.items():
            if name in self.status_flags:
                b[3] |= mask
        b[4] = 0x21
        b[5] = _clamp_u8(self.boost_time_remaining_minutes)
        b[6] = 0x0A
        for name, mask in ALARM_FLAGS_BYTE7.items():
            if name in self.alarm_flags:
                b[7] |= mask
        for name, mask in ALARM_FLAGS_BYTE8.items():
            if name in self.alarm_flags:
                b[8] |= mask
        b[10] = _clamp_u8(self.afterheating_setpoint_supply)
        b[11] = _clamp_u8(self.afterheating_setpoint_room)
        b[12] = _clamp_u8(self.fan_speed)
        b[13] = _clamp_u8(self.fan_speed)
        b[14] = _clamp_u8(self.operating_mode)
        if self.boost_active:
            b[19] |= 0x20
        if "preheating" in self.status_flags:
            b[19] |= 0x40
        b[20] = 0x07
        return build_broadcast(MSG_LIVE_STATUS, bytes(b), bank=BANK_USER)

    def encode_msg10_response(self, dst_addr: int) -> bytes:
        # Poll response has NO BANK/FLAG header; 8 big-endian signed int16 (0.1 °C) + 2 trailing bytes
        body = struct.pack(
            ">8hH",
            int(round(self.temps["outdoor"] * 10)),
            int(round(self.temps["supply"] * 10)),
            int(round(self.temps["extract"] * 10)),
            int(round(self.temps["supply_heated"] * 10)),
            int(round(self.temps["t5"] * 10)),
            int(round(self.temps["t6"] * 10)),
            int(round(self.temps["t7"] * 10)),
            int(round(self.temps["exhaust"] * 10)),
            0,
        )
        return build_raw_frame(CTRL_RESPONSE, dst_addr, ADDR_UNIT, MSG_POLL_TEMPS, body)

    def encode_msg11_response(self, dst_addr: int) -> bytes:
        body = bytearray(23)
        struct.pack_into(">H", body, 0, int(round(self.supply_24v * 10)))
        struct.pack_into(">H", body, 10, int(round(self.supply_5v * 100)))
        struct.pack_into(">h", body, 14, int(round(self.temps["dcc"])))
        body[18] = _clamp_u8(self.extract_fan_rpm // 10)
        body[19] = _clamp_u8(self.supply_fan_rpm // 10)
        body[22] = _clamp_u8(self.efficiency)
        return build_raw_frame(CTRL_RESPONSE, dst_addr, ADDR_UNIT, MSG_POLL_STATUS, bytes(body))

    def encode_rotating_config_frames(self) -> list[bytes]:
        dt = self.get_unit_datetime()
        model_bytes = self.model.encode("ascii", errors="ignore")[:7].ljust(8, b"\x00")
        return [
            build_broadcast(
                MSG_MODE_FAN,
                bytes([self.operating_mode, self.unit_state, self.display_mode, self.fan_speed, 0x0A, 0x04, 0x00, self.boost_timer]),
                bank=BANK_CONFIG,
            ),
            build_broadcast(MSG_SUPPLY_FAN_CURVE, bytes(self.supply_fan_curve), bank=BANK_CONFIG),
            build_broadcast(MSG_EXTRACT_FAN_CURVE, bytes(self.extract_fan_curve), bank=BANK_CONFIG),
            build_broadcast(MSG_BOOST_CONFIG, bytes([0x0A, 0x02 if self.boost_enabled else 0x01, 0, 0, 0, 1, 1, 0]), bank=BANK_CONFIG),
            build_broadcast(MSG_CLOCK_CONFIG, bytes([0x02, 0x3C, 0x02 if self.clock_enabled else 0x01, 2, 10, 50, 0, 0]), bank=BANK_CONFIG),
            # Bank 0x00 (should be ignored by decoder) + Bank 0x01 (active config)
            build_broadcast(MSG_SUMMER_COOLING, bytes([0, 99, 99, 99, 0, 15, 25]), bank=BANK_USER),
            build_broadcast(
                MSG_SUMMER_COOLING,
                bytes([0, self.summer_cooling_setpoint, self.summer_cooling_outdoor_limit, self.summer_cooling_indoor_limit, 0, 15, 25]),
                bank=BANK_CONFIG,
            ),
            build_broadcast(MSG_REHEATING, struct.pack(">HBBBBBBBBB", 0, 0, 0, 1, 1, 0xFF, 0, 0x96, 1, 0x18), bank=BANK_USER),
            build_broadcast(
                MSG_REHEATING,
                struct.pack(">HBBBBBBBBB", int(round(self.reheating_setpoint * 10)), 0x03 if self.reheating_enabled else 0x00, 0, 2, 1, 0xFF, 0, 0x96, 1, 0x18),
                bank=BANK_CONFIG,
            ),
            build_broadcast(MSG_SERVICE_CONFIG, bytes([self.service_reminder_interval_months, 5, 2, 50, 3, 30, self.sensor_fault_mask, 60]), bank=BANK_CONFIG),
            build_broadcast(MSG_UNIT_CLOCK, bytes([dt.weekday(), dt.hour, dt.minute, dt.second]), bank=BANK_USER),
            build_broadcast(MSG_WEEKLY_CLOCK, bytes([1 if self.weekly_clock_enabled else 0]), bank=BANK_CONFIG),
            build_broadcast(MSG_FIRMWARE_VERSION, bytes([1, self.rc_version[0], self.rc_version[1], 4, 0x85, self.fst_version[0], self.fst_version[1], 0, 0, 0, 0, 0, 0, 0]), bank=BANK_CONFIG),
            build_broadcast(MSG_PREHEATING, struct.pack(">BBBbBB", 2, 7, 2, _clamp_i8(self.preheating_setpoint), 0, 50), bank=BANK_CONFIG),
            build_broadcast(MSG_TEMP_LIMITS, bytes([self.supply_temp_min, self.supply_temp_max, self.room_temp_min, self.room_temp_max]), bank=BANK_CONFIG),
            build_broadcast(MSG_SERVICE_REMINDER, bytes([1, 0x02 if self.service_reminder_enabled else 0x01, 0, 0, 0, 0, 0, 0]), bank=BANK_CONFIG),
            build_broadcast(MSG_UNIT_MODEL, model_bytes + bytes(13), bank=BANK_FACTORY),
            build_broadcast(MSG_PROFILE_FAN_SPEEDS, bytes(self.profile_fan_speeds + [3, 3, 3]), bank=BANK_CONFIG),
        ]

    # ---- Incoming Write Command Handler ----

    def handle_write_command(self, frame: ParsedFrame) -> bytes | None:
        if frame.msg_type == MSG_SET_MODE_FAN and len(frame.payload) >= 8:
            if frame.flag & 0x01:
                mode = frame.payload[0]
                boost_min = frame.payload[7] if (frame.flag & 0x80) else 0
                self.set_operating_mode(mode, boost_min)
            if frame.flag & 0x08:
                self.set_fan_speed(frame.payload[3] & 0x0F)
            return build_frame(
                CTRL_RESPONSE,
                frame.src,
                ADDR_UNIT,
                MSG_SET_MODE_FAN,
                bank=frame.bank,
                flag=frame.flag,
                payload=bytes([ACK_OK, self.operating_mode, self.fan_speed]),
            )

        if frame.msg_type == MSG_SET_FIREPLACE and len(frame.payload) >= 5:
            if frame.flag & FLAG_FIREPLACE_ACTIVE:
                self.set_fireplace(frame.payload[4] == 0x02)
            return build_frame(
                CTRL_RESPONSE,
                frame.src,
                ADDR_UNIT,
                MSG_SET_FIREPLACE,
                bank=frame.bank,
                flag=frame.flag,
                payload=bytes([ACK_OK]),
            )

        if frame.msg_type == MSG_SET_UNIT_CLOCK and len(frame.payload) >= 4:
            target_wd, target_h, target_m, target_s = frame.payload[0], frame.payload[1], frame.payload[2], frame.payload[3]
            now = datetime.datetime.now()
            day_delta = (target_wd - now.weekday()) % 7
            target = now.replace(hour=target_h % 24, minute=target_m % 60, second=target_s % 60, microsecond=0) + datetime.timedelta(days=day_delta)
            self.clock_offset_seconds = (target - now).total_seconds()
            return build_frame(
                CTRL_RESPONSE,
                frame.src,
                ADDR_UNIT,
                MSG_SET_UNIT_CLOCK,
                bank=frame.bank,
                flag=frame.flag,
                payload=bytes([ACK_OK]),
            )

        return None

    def to_dict(self) -> dict[str, Any]:
        dt = self.get_unit_datetime()
        return {
            "model": self.model,
            "rcVersion": f"{self.rc_version[0]}.{self.rc_version[1]}",
            "fstVersion": f"{self.fst_version[0]}.{self.fst_version[1]}",
            "operatingMode": self.operating_mode,
            "fanSpeed": self.fan_speed,
            "boostTimer": self.boost_timer,
            "boostActive": self.boost_active,
            "boostTimeRemaining": self.boost_time_remaining_minutes,
            "supplyFanRpm": self.supply_fan_rpm,
            "extractFanRpm": self.extract_fan_rpm,
            "efficiency": self.efficiency,
            "temps": dict(self.temps),
            "supply24V": self.supply_24v,
            "supply5V": self.supply_5v,
            "statusFlags": sorted(self.status_flags),
            "alarmFlags": sorted(self.alarm_flags),
            "unitWeekday": dt.weekday(),
            "unitTime": dt.strftime("%H:%M:%S"),
        }
