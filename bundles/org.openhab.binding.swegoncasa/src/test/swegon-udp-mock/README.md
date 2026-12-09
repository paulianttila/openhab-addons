# Swegon Casa UDP Mock (for `org.openhab.binding.swegoncasa`)

Zero-dependency Python 3 mock simulating a **Swegon Casa W100 EC** ventilation unit on an RS-485-to-Ethernet UDP gateway (~750 ms bus cycle, broadcasts `0x73`/`0x71`/config blocks, `0xAA` address registration, `0xA0` token polling, `0x10`/`0x11` poll responses, `0x20`/`0x30`/`0x54` write commands & ACKs, and an optional virtual Modbus gateway at `0x01`).

## 1. Start the Mock Server

```bash
python3 src/test/swegon-udp-mock/mock_server.py
```

Optional flags:

- `--target-host 127.0.0.1 --target-port 9999` — openHAB `swegoncasa:udp` listen address/port
- `--local-port 9998` — local UDP port for receiving slave replies from openHAB
- `--http-port 8089` — HTTP control & fault-injection API port
- `--cycle-ms 750` — RS-485 bus cycle period in milliseconds
- `--with-modbus-gw` — simulate an external Modbus gateway at `0x01` alternating `0x10`/`0x11` polls
- `--model "W100 EC"` — simulated unit model string (`0x97`)

## 2. Configure openHAB Thing

Add a `swegoncasa:udp` Thing pointing to port `9999` (openHAB automatically learns the mock's source IP/port `127.0.0.1:9998` from the first received datagram):

```java
Thing swegoncasa:udp:casa "Swegon Casa Mock" [
    port=9999,
    enableControl=true,
    enablePolling=true,
    pollInterval=10
]
```

## 3. Trigger Events & Fault Injection (`curl`)

```bash
# Inspect live unit state & registered RS-485 slaves
curl http://127.0.0.1:8089/_mock/state

# Override outdoor temperature to -12.5 °C
curl -X POST http://127.0.0.1:8089/_mock/temp/outdoor/-12.5

# Simulate display panel changing mode or fan speed
curl -X POST http://127.0.0.1:8089/_mock/mode/boost
curl -X POST http://127.0.0.1:8089/_mock/fanspeed/4

# Trigger / clear an alarm (filter_guard, service_reminder, efficiency, supply_fan_failure, ...)
curl -X POST http://127.0.0.1:8089/_mock/alarm/filter_guard/on
curl -X POST http://127.0.0.1:8089/_mock/alarm/filter_guard/off

# Toggle status flags (heating, cooling, bypass, preheating, reheating, defrosting, fireplace)
curl -X POST http://127.0.0.1:8089/_mock/status/defrosting/on

# Toggle virtual Modbus gateway at 0x01 (tests active-polling auto-suppression & 30 s resume)
curl -X POST http://127.0.0.1:8089/_mock/modbus-gw/on
curl -X POST http://127.0.0.1:8089/_mock/modbus-gw/off

# Drop 0xA0 tokens for 8 seconds (tests 5 s token timeout & 0xAA re-claim)
curl -X POST http://127.0.0.1:8089/_mock/drop-tokens/8

# Pause all UDP transmissions (tests openHAB offlineTimeout -> OFFLINE -> ONLINE)
curl -X POST http://127.0.0.1:8089/_mock/pause/on
curl -X POST http://127.0.0.1:8089/_mock/pause/off

# Inject corrupted CRCs (tests FrameExtractor resilience)
curl -X POST http://127.0.0.1:8089/_mock/corrupt-crc/on
curl -X POST http://127.0.0.1:8089/_mock/corrupt-crc/off
```
