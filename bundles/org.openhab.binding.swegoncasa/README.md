# Swegon Casa Binding

This binding integrates **Swegon Casa** ventilation units (tested with W100 EC, compatible with Casa models using the Premium control panel) directly over the unit's RS-485 bus.

## Supported Things

| Thing Type | Description |
|---|---|
| `udp` | Swegon Casa ventilation unit connected via an RS-485-to-Ethernet UDP gateway (e.g. USR-TCP232-24). |
| `serial` | Swegon Casa ventilation unit connected directly via an RS-485 serial adapter (`38400` baud, `8N1`). |

## Hardware Setup

Connect an RS-485 transceiver or RS-485-to-Ethernet converter to the Swegon Casa Premium control panel RS-485 bus using:

- **Baud rate:** 38400
- **Data bits:** 8
- **Parity:** None
- **Stop bits:** 1

For UDP gateways, configure the converter to forward raw RS-485 frames to openHAB's configured UDP port (default `9999`).

## Thing Configuration

### `udp` Thing

| Parameter | Type | Default | Description |
|---|---|---|---|
| `port` | integer | `9999` | Local UDP port to listen for RS-485 frames. |
| `sendHost` | text | _(auto)_ | Optional target IP/hostname for outgoing UDP frames. Defaults to source IP of last received packet. |
| `sendPort` | integer | `0` | Optional target UDP port for outgoing frames. `0` uses the source port of the last received packet. |
| `enableControl` | boolean | `false` | Enable RS-485 bus registration (`0xAA`/`0xA0`) and write commands. |
| `enablePolling` | boolean | `false` | Enable active `0x10`/`0x11` polling (0.1 °C temps & voltages) on idle `0xA0` tokens when no Modbus gateway is present. Requires `enableControl=true`. |
| `pollInterval` | integer | `10` | Minimum interval in seconds between active `0x10`/`0x11` poll cycles. |
| `throttleTime` | integer | `5` | Minimum interval in seconds between decoding identical message types (`0` disables throttling). |
| `refreshInterval` | integer | `300` | Interval in seconds after which unchanged channel values are re-published (`0` publishes on change only). |
| `offlineTimeout` | integer | `60` | Time in seconds without valid frames before marking the Thing `OFFLINE`. |

### `serial` Thing

| Parameter | Type | Default | Description |
|---|---|---|---|
| `serialPort` | text | _(required)_ | Serial port connected to the RS-485 bus (e.g. `/dev/ttyUSB0`). |
| `enableControl` | boolean | `false` | Enable RS-485 bus registration (`0xAA`/`0xA0`) and write commands. |
| `enablePolling` | boolean | `false` | Enable active `0x10`/`0x11` polling (0.1 °C temps & voltages) on idle `0xA0` tokens when no Modbus gateway is present. Requires `enableControl=true`. |
| `pollInterval` | integer | `10` | Minimum interval in seconds between active `0x10`/`0x11` poll cycles. |
| `throttleTime` | integer | `5` | Minimum interval in seconds between decoding identical message types (`0` disables throttling). |
| `refreshInterval` | integer | `300` | Interval in seconds after which unchanged channel values are re-published. |
| `offlineTimeout` | integer | `60` | Time in seconds without valid frames before marking the Thing `OFFLINE`. |

## Channels

Channels are organized into 7 groups:

- **`control`**: `operating-mode` (`String`: `AWAY`/`HOME`/`BOOST`), `fan-speed` (`Number`: `1`–`5`), `boost-timer` (`Number:Time`, `0`–`240 min`), `boost-active` (`Switch`), `boost-time-remaining` (`Number:Time`), `fireplace-function` (`Switch`), plus advanced `unit-status`, `unit-state`, `display-mode`.
- **`temperature`**: `outdoor` (T1), `supply` (T2), `extract` (T3), `supply-heated` (T4), `exhaust` (T8), plus advanced `t5`–`t7` and high-resolution (`0.1 °C`) `*-precise` channels (when `0x10` poll responses are present on the bus).
- **`ventilation`**: `supply-fan-speed` (rpm), `extract-fan-speed` (rpm), `efficiency` (%), `humidity` (%), `co2` (ppm), plus advanced `calc-supply-efficiency`, `calc-extract-efficiency`, `supply-fan-virtual-speed`, `extract-fan-virtual-speed`.
- **`status`**: `heating`, `cooling`, `bypass`, `preheating`, `reheating`, `defrosting`, plus advanced protection and external-input status flags.
- **`alarm`**: `reheating-freezing`, `reheating-overheat`, `ir-sensor-failure`, `supply-fan-failure`, `extract-fan-failure`, `temperature-deviation-failure`, `efficiency-alarm`, `filter-guard-alarm`, `service-reminder`, `temperature-failure`.
- **`settings`** _(advanced)_: Read-only decoded unit configuration (`reheating-setpoint`, `reheating-enabled`, `preheating-setpoint`, summer cooling limits, temperature limits, profile fan speeds, fan speed curves, clock/service settings).
- **`diagnostic`** _(advanced)_: `supply-24v`, `supply-5v`, `dcc-temp`, `sensor-fault-mask`.

Write commands on `control#operating-mode`, `control#fan-speed`, `control#boost-timer`, and `control#fireplace-function` require `enableControl=true`.

## Thing Actions

```java
val actions = getActions("swegoncasa", "swegoncasa:udp:casa")
actions.syncClock()
actions.setBoost(30)
actions.setOperatingMode("HOME")
actions.setFanSpeed(3)
actions.activateFireplaceFunction(true)
```

## Full Example

### `swegoncasa.things`

```java
Thing swegoncasa:udp:casa "Swegon Casa W100" [ port=9999, enableControl=true ]
```

### `swegoncasa.items`

```java
String             Casa_Mode         "Operating Mode"            { channel="swegoncasa:udp:casa:control#operating-mode" }
Number             Casa_FanSpeed     "Fan Speed"                 { channel="swegoncasa:udp:casa:control#fan-speed" }
Number:Time        Casa_BoostTimer   "Boost Timer [%d min]"      { channel="swegoncasa:udp:casa:control#boost-timer" }
Switch             Casa_Fireplace    "Fireplace Function"        { channel="swegoncasa:udp:casa:control#fireplace-function" }
Number:Temperature Casa_OutdoorTemp  "Outdoor Temp [%.0f °C]"    { channel="swegoncasa:udp:casa:temperature#outdoor" }
Number:Temperature Casa_SupplyTemp   "Supply Temp [%.0f °C]"     { channel="swegoncasa:udp:casa:temperature#supply" }
Number:Temperature Casa_ExtractTemp  "Extract Temp [%.0f °C]"    { channel="swegoncasa:udp:casa:temperature#extract" }
Number:Temperature Casa_ExhaustTemp  "Exhaust Temp [%.0f °C]"    { channel="swegoncasa:udp:casa:temperature#exhaust" }
Number             Casa_SupplyRpm    "Supply Fan [%d rpm]"       { channel="swegoncasa:udp:casa:ventilation#supply-fan-speed" }
Number             Casa_ExtractRpm   "Extract Fan [%d rpm]"      { channel="swegoncasa:udp:casa:ventilation#extract-fan-speed" }
Number:Dimensionless Casa_Efficiency "Efficiency [%d %%]"        { channel="swegoncasa:udp:casa:ventilation#efficiency" }
```
