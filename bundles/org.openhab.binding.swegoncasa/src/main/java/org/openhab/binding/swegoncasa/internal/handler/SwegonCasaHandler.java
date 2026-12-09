/*
 * Copyright (c) 2010-2026 Contributors to the openHAB project
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.openhab.binding.swegoncasa.internal.handler;

import static org.openhab.binding.swegoncasa.internal.SwegonCasaBindingConstants.*;
import static org.openhab.binding.swegoncasa.internal.protocol.SwegonProtocol.*;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.swegoncasa.internal.config.SwegonCasaConfiguration;
import org.openhab.binding.swegoncasa.internal.connection.SerialConnector;
import org.openhab.binding.swegoncasa.internal.connection.SwegonConnector;
import org.openhab.binding.swegoncasa.internal.connection.SwegonFrameListener;
import org.openhab.binding.swegoncasa.internal.connection.UdpConnector;
import org.openhab.binding.swegoncasa.internal.protocol.BusController;
import org.openhab.binding.swegoncasa.internal.protocol.MessageDecoder;
import org.openhab.binding.swegoncasa.internal.protocol.PendingCommand;
import org.openhab.binding.swegoncasa.internal.protocol.SwegonFrame;
import org.openhab.binding.swegoncasa.internal.protocol.SwegonFrames;
import org.openhab.binding.swegoncasa.internal.protocol.SwegonProtocol.OperatingMode;
import org.openhab.core.io.transport.serial.SerialPortManager;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Thing handler for Swegon Casa ventilation units connected via UDP or Serial RS-485.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class SwegonCasaHandler extends BaseThingHandler implements SwegonFrameListener {

    private final Logger logger = LoggerFactory.getLogger(SwegonCasaHandler.class);
    private final SerialPortManager serialPortManager;
    private final LongSupplier nanoClock;

    private final Map<String, Long> lastFrameByKeyNanos = new ConcurrentHashMap<>();
    private final Map<String, CachedState> stateCache = new ConcurrentHashMap<>();

    private SwegonCasaConfiguration config = new SwegonCasaConfiguration();
    private volatile @Nullable SwegonConnector connector;
    private volatile @Nullable BusController busController;
    private volatile @Nullable ScheduledFuture<?> watchdogJob;
    private volatile long lastValidFrameNanos;

    private record CachedState(State state, long updatedNanos) {
    }

    public SwegonCasaHandler(Thing thing, SerialPortManager serialPortManager) {
        this(thing, serialPortManager, System::nanoTime);
    }

    SwegonCasaHandler(Thing thing, SerialPortManager serialPortManager, LongSupplier nanoClock) {
        super(thing);
        this.serialPortManager = serialPortManager;
        this.nanoClock = nanoClock;
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return Set.of(SwegonCasaActions.class);
    }

    @Override
    public void initialize() {
        SwegonCasaConfiguration cfg = getConfigAs(SwegonCasaConfiguration.class);
        if (THING_TYPE_UDP.equals(thing.getThingTypeUID())) {
            if (cfg.port < 1 || cfg.port > 65535) {
                updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                        "UDP port must be between 1 and 65535");
                return;
            }
            if (cfg.sendPort < 0 || cfg.sendPort > 65535) {
                updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                        "UDP send port must be between 0 and 65535");
                return;
            }
        } else if (THING_TYPE_SERIAL.equals(thing.getThingTypeUID())) {
            if (cfg.serialPort.isBlank()) {
                updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                        "Serial port must be configured");
                return;
            }
        }
        if (cfg.pollInterval < 1) {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                    "Poll interval must be at least 1 second");
            return;
        }

        boolean effectivePolling = cfg.enablePolling;
        if (effectivePolling && !cfg.enableControl) {
            logger.warn("Active 0x10/0x11 polling requires enableControl=true; polling will remain disabled");
            effectivePolling = false;
        }

        this.config = cfg;
        this.lastFrameByKeyNanos.clear();
        this.stateCache.clear();
        this.lastValidFrameNanos = 0L;

        SwegonConnector conn = createConnector(cfg);
        this.connector = conn;
        this.busController = new BusController(cfg.enableControl, effectivePolling,
                TimeUnit.SECONDS.toNanos(cfg.pollInterval), conn::send, this::onModeFanConfirmed, nanoClock,
                BusController.DEFAULT_TOKEN_TIMEOUT_NANOS);

        logger.debug(
                "Initializing {} ({}): control={}, polling={}, pollInterval={}s, throttle={}s, refresh={}s, offlineTimeout={}s",
                thing.getUID(), thing.getThingTypeUID().getId(), cfg.enableControl, effectivePolling, cfg.pollInterval,
                cfg.throttleTime, cfg.refreshInterval, cfg.offlineTimeout);

        updateStatus(ThingStatus.UNKNOWN, ThingStatusDetail.NONE, "Waiting for data from Swegon Casa unit");

        scheduler.submit(() -> {
            try {
                conn.connect(this);
                startWatchdog();
            } catch (IOException e) {
                logger.warn("Failed to open Swegon Casa connection: {}", e.getMessage());
                updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
            }
        });
    }

    @Override
    public void dispose() {
        logger.debug("Disposing {}", thing.getUID());
        ScheduledFuture<?> job = this.watchdogJob;
        this.watchdogJob = null;
        if (job != null) {
            job.cancel(true);
        }

        SwegonConnector conn = this.connector;
        this.connector = null;
        if (conn != null) {
            conn.disconnect();
        }

        BusController bus = this.busController;
        this.busController = null;
        if (bus != null) {
            bus.clear();
        }

        lastFrameByKeyNanos.clear();
        stateCache.clear();
    }

    protected SwegonConnector createConnector(SwegonCasaConfiguration cfg) {
        String uid = thing.getUID().getAsString();
        if (THING_TYPE_SERIAL.equals(thing.getThingTypeUID())) {
            return new SerialConnector(serialPortManager, cfg.serialPort, "OH-binding-" + uid + "-serial");
        }
        return new UdpConnector(cfg.port, cfg.sendHost, cfg.sendPort, "OH-binding-" + uid + "-udp");
    }

    private void startWatchdog() {
        ScheduledFuture<?> existing = this.watchdogJob;
        if (existing != null) {
            existing.cancel(false);
        }
        this.watchdogJob = scheduler.scheduleWithFixedDelay(this::checkLiveness, 10, 10, TimeUnit.SECONDS);
    }

    void checkLiveness() {
        long lastFrame = this.lastValidFrameNanos;
        if (lastFrame == 0L) {
            return;
        }
        long timeoutNanos = TimeUnit.SECONDS.toNanos(Math.max(10, config.offlineTimeout));
        if ((nanoClock.getAsLong() - lastFrame) > timeoutNanos && thing.getStatus() == ThingStatus.ONLINE) {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR,
                    "No valid frames received from Swegon Casa unit for " + config.offlineTimeout + " s");
        }
    }

    @Override
    public void onFrameReceived(SwegonFrame frame) {
        long now = nanoClock.getAsLong();
        lastValidFrameNanos = now;
        if (thing.getStatus() != ThingStatus.ONLINE) {
            logger.debug("Received valid frame from Swegon Casa unit ({}); marking {} ONLINE", frame, thing.getUID());
            updateStatus(ThingStatus.ONLINE);
        }

        // Bus arbitration must run immediately and never be throttled
        BusController bus = this.busController;
        if (bus != null) {
            bus.onFrame(frame);
        }

        if (!frame.isBroadcast() && !frame.isPollResponse()) {
            logger.trace("Ignoring non-broadcast frame {}", frame);
            return;
        }

        String frameKey = frame.getFrameKey();
        if (config.throttleTime > 0) {
            Long prevNanos = lastFrameByKeyNanos.get(frameKey);
            if (prevNanos != null && (now - prevNanos) < TimeUnit.SECONDS.toNanos(config.throttleTime)) {
                logger.trace("Throttled frame {}", frameKey);
                return;
            }
        }
        lastFrameByKeyNanos.put(frameKey, now);

        Map<String, Object> decoded = MessageDecoder.decode(frame);
        if (decoded == null || decoded.isEmpty()) {
            logger.trace("Unsupported or empty frame {}", frame);
            return;
        }

        logger.debug("Decoded {} -> {}", frameKey, decoded);
        for (Map.Entry<String, Object> entry : decoded.entrySet()) {
            applyDecodedValue(entry.getKey(), entry.getValue(), now);
        }
    }

    @Override
    public void onConnectionError(String reason) {
        logger.debug("Connection error on {}: {}", thing.getUID(), reason);
        updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR, reason);
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        String channelId = channelUID.getId();
        logger.debug("Received command {} for channel {}", command, channelId);
        if (command instanceof RefreshType) {
            CachedState cached = stateCache.get(channelId);
            if (cached != null) {
                updateState(channelUID, cached.state());
            }
            return;
        }

        switch (channelId) {
            case CHANNEL_OPERATING_MODE -> setOperatingMode(command.toString());
            case CHANNEL_FAN_SPEED -> {
                if (command instanceof Number num) {
                    setFanSpeed(num.intValue());
                } else {
                    logger.warn("Unsupported command {} for channel {}", command, channelId);
                }
            }
            case CHANNEL_BOOST_TIMER -> {
                int minutes;
                if (command instanceof QuantityType<?> qty) {
                    QuantityType<?> inMin = qty.toUnit(Units.MINUTE);
                    minutes = inMin != null ? inMin.intValue() : qty.intValue();
                } else if (command instanceof Number num) {
                    minutes = num.intValue();
                } else {
                    logger.warn("Unsupported command {} for channel {}", command, channelId);
                    return;
                }
                setBoost(minutes);
            }
            case CHANNEL_FIREPLACE_FUNCTION -> {
                if (command instanceof OnOffType onOff) {
                    activateFireplaceFunction(onOff == OnOffType.ON);
                } else {
                    logger.warn("Unsupported command {} for channel {}", command, channelId);
                }
            }
            default -> logger.debug("Ignoring command {} for read-only channel {}", command, channelId);
        }
    }

    public boolean setOperatingMode(String modeName) {
        OperatingMode mode = OperatingMode.parse(modeName);
        if (mode == null) {
            logger.warn("Invalid operating mode '{}'; expected AWAY, HOME, or BOOST", modeName);
            return false;
        }
        return enqueueCommand(new PendingCommand("setOperatingMode=" + mode.name(),
                addr -> SwegonFrames.buildSetOperatingMode(addr, mode, 0), MSG_SET_MODE_FAN, FLAG_OPERATING_MODE));
    }

    public boolean setFanSpeed(int speed) {
        if (speed < 1 || speed > 5) {
            logger.warn("Fan speed out of range (1-5): {}", speed);
            return false;
        }
        return enqueueCommand(new PendingCommand("setFanSpeed=" + speed,
                addr -> SwegonFrames.buildSetFanSpeed(addr, speed), MSG_SET_MODE_FAN, FLAG_FAN_SPEED));
    }

    public boolean setBoost(int minutes) {
        if (minutes < 0 || minutes > 240) {
            logger.warn("Boost duration out of range (0-240 min): {}", minutes);
            return false;
        }
        return enqueueCommand(new PendingCommand("setBoost=" + minutes + "min",
                addr -> SwegonFrames.buildSetBoost(addr, minutes), MSG_SET_MODE_FAN, FLAG_OPERATING_MODE));
    }

    public boolean activateFireplaceFunction(boolean enabled) {
        return enqueueCommand(new PendingCommand("activateFireplaceFunction=" + (enabled ? "ON" : "OFF"),
                addr -> SwegonFrames.buildSetFireplace(addr, enabled), MSG_SET_FIREPLACE, FLAG_FIREPLACE_ACTIVE));
    }

    public boolean syncClock() {
        return syncClock(null);
    }

    public boolean syncClock(@Nullable LocalDateTime dateTime) {
        return enqueueCommand(new PendingCommand("syncClock", addr -> {
            LocalDateTime target = dateTime != null ? dateTime : LocalDateTime.now();
            int weekday = target.getDayOfWeek().getValue() - 1; // 0=Mon..6=Sun
            return SwegonFrames.buildSetClock(addr, weekday, target.getHour(), target.getMinute(), target.getSecond());
        }, MSG_SET_UNIT_CLOCK, FLAG_CLOCK_ALL));
    }

    private boolean enqueueCommand(PendingCommand cmd) {
        BusController bus = this.busController;
        if (bus == null) {
            logger.warn("Cannot queue command {}: handler not initialized", cmd.getName());
            return false;
        }
        return bus.enqueue(cmd);
    }

    private void onModeFanConfirmed(int operatingMode, int fanSpeed) {
        long now = nanoClock.getAsLong();
        publishState(CHANNEL_OPERATING_MODE, new StringType(formatOperatingMode(operatingMode)), now);
        publishState(CHANNEL_FAN_SPEED, new DecimalType(fanSpeed), now);
    }

    private void applyDecodedValue(String key, Object value, long now) {
        switch (key) {
            // Thing properties
            case "unitModel" -> updatePropertyIfChanged(Thing.PROPERTY_MODEL_ID, value.toString());
            case "rcVersion" -> updatePropertyIfChanged(PROPERTY_RC_VERSION, value.toString());
            case "fstVersion" -> updatePropertyIfChanged(PROPERTY_FST_VERSION, value.toString());

            // Control
            case "operatingMode" -> publishState(CHANNEL_OPERATING_MODE,
                    new StringType(formatOperatingMode(((Number) value).intValue())), now);
            case "fanSpeed" -> publishNumber(CHANNEL_FAN_SPEED, value, now);
            case "boostTimer" -> publishQuantity(CHANNEL_BOOST_TIMER, value, Units.MINUTE, now);
            case "boostActive" -> publishSwitch(CHANNEL_BOOST_ACTIVE, value, now);
            case "boostTimeRemaining" -> publishQuantity(CHANNEL_BOOST_TIME_REMAINING, value, Units.MINUTE, now);
            case "fireplaceFunctionState" -> publishSwitch(CHANNEL_FIREPLACE_FUNCTION, value, now);
            case "unitStatus" -> publishState(CHANNEL_UNIT_STATUS,
                    new StringType(formatOperatingMode(((Number) value).intValue())), now);
            case "unitState" -> publishNumber(CHANNEL_UNIT_STATE, value, now);
            case "displayMode" -> publishNumber(CHANNEL_DISPLAY_MODE, value, now);

            // Temperatures (1 °C)
            case "outdoorTemp" -> publishQuantity(CHANNEL_OUTDOOR_TEMP, value, SIUnits.CELSIUS, now);
            case "supplyTemp" -> publishQuantity(CHANNEL_SUPPLY_TEMP, value, SIUnits.CELSIUS, now);
            case "extractTemp" -> publishQuantity(CHANNEL_EXTRACT_TEMP, value, SIUnits.CELSIUS, now);
            case "supplyTempHeated" -> publishQuantity(CHANNEL_SUPPLY_HEATED_TEMP, value, SIUnits.CELSIUS, now);
            case "t5" -> publishQuantity(CHANNEL_T5_TEMP, value, SIUnits.CELSIUS, now);
            case "t6" -> publishQuantity(CHANNEL_T6_TEMP, value, SIUnits.CELSIUS, now);
            case "t7" -> publishQuantity(CHANNEL_T7_TEMP, value, SIUnits.CELSIUS, now);
            case "exhaustTemp" -> publishQuantity(CHANNEL_EXHAUST_TEMP, value, SIUnits.CELSIUS, now);

            // Precise temperatures (0.1 °C)
            case "outdoorTempPrecise" -> publishQuantity(CHANNEL_OUTDOOR_TEMP_PRECISE, value, SIUnits.CELSIUS, now);
            case "supplyTempPrecise" -> publishQuantity(CHANNEL_SUPPLY_TEMP_PRECISE, value, SIUnits.CELSIUS, now);
            case "extractTempPrecise" -> publishQuantity(CHANNEL_EXTRACT_TEMP_PRECISE, value, SIUnits.CELSIUS, now);
            case "supplyTempHeatedPrecise" ->
                publishQuantity(CHANNEL_SUPPLY_HEATED_TEMP_PRECISE, value, SIUnits.CELSIUS, now);
            case "t5Precise" -> publishQuantity(CHANNEL_T5_TEMP_PRECISE, value, SIUnits.CELSIUS, now);
            case "t6Precise" -> publishQuantity(CHANNEL_T6_TEMP_PRECISE, value, SIUnits.CELSIUS, now);
            case "t7Precise" -> publishQuantity(CHANNEL_T7_TEMP_PRECISE, value, SIUnits.CELSIUS, now);
            case "t8Precise" -> publishQuantity(CHANNEL_EXHAUST_TEMP_PRECISE, value, SIUnits.CELSIUS, now);

            // Ventilation
            case "supplyFanSpeed" -> publishNumber(CHANNEL_SUPPLY_FAN_SPEED, value, now);
            case "extractFanSpeed" -> publishNumber(CHANNEL_EXTRACT_FAN_SPEED, value, now);
            case "efficiency" -> publishQuantity(CHANNEL_EFFICIENCY, value, Units.PERCENT, now);
            case "calcSupplyEfficiency" -> publishQuantity(CHANNEL_CALC_SUPPLY_EFFICIENCY, value, Units.PERCENT, now);
            case "calcExtractEfficiency" -> publishQuantity(CHANNEL_CALC_EXTRACT_EFFICIENCY, value, Units.PERCENT, now);
            case "humidity" -> publishQuantity(CHANNEL_HUMIDITY, value, Units.PERCENT, now);
            case "co2" -> publishQuantity(CHANNEL_CO2, value, Units.PARTS_PER_MILLION, now);
            case "supplyFanVirtualSpeed" -> publishNumber(CHANNEL_SUPPLY_FAN_VIRTUAL_SPEED, value, now);
            case "extractFanVirtualSpeed" -> publishNumber(CHANNEL_EXTRACT_FAN_VIRTUAL_SPEED, value, now);

            // Status flags
            case "heatingState" -> publishSwitch(CHANNEL_HEATING, value, now);
            case "coolingState" -> publishSwitch(CHANNEL_COOLING, value, now);
            case "bypassState" -> publishSwitch(CHANNEL_BYPASS, value, now);
            case "freezeProtectionState" -> publishSwitch(CHANNEL_FREEZE_PROTECTION, value, now);
            case "preheatingState" -> publishSwitch(CHANNEL_PREHEATING, value, now);
            case "chillingState" -> publishSwitch(CHANNEL_CHILLING, value, now);
            case "preheaterOverheatState" -> publishSwitch(CHANNEL_PREHEATER_OVERHEAT, value, now);
            case "reheatingState" -> publishSwitch(CHANNEL_REHEATING, value, now);
            case "underpressureCompensationState" -> publishSwitch(CHANNEL_UNDERPRESSURE_COMPENSATION, value, now);
            case "externalBoostState" -> publishSwitch(CHANNEL_EXTERNAL_BOOST, value, now);
            case "humidityBoostState" -> publishSwitch(CHANNEL_HUMIDITY_BOOST, value, now);
            case "co2BoostState" -> publishSwitch(CHANNEL_CO2_BOOST, value, now);
            case "defrostingState" -> publishSwitch(CHANNEL_DEFROSTING, value, now);
            case "defrostStarterMode" -> publishSwitch(CHANNEL_DEFROST_STARTER_MODE, value, now);
            case "tfStopState" -> publishSwitch(CHANNEL_TF_STOP, value, now);
            case "externalBoostFunctionState" -> publishSwitch(CHANNEL_EXTERNAL_BOOST_FUNCTION, value, now);
            case "externalFireplaceFunctionState" -> publishSwitch(CHANNEL_EXTERNAL_FIREPLACE_FUNCTION, value, now);
            case "filterGuardStatus" -> publishSwitch(CHANNEL_FILTER_GUARD, value, now);
            case "irFreezeProtectionStatus" -> publishSwitch(CHANNEL_IR_FREEZE_PROTECTION, value, now);
            case "emergencyStopState" -> publishSwitch(CHANNEL_EMERGENCY_STOP, value, now);

            // Alarms
            case "reheatingFreezingAlarm" -> publishSwitch(CHANNEL_REHEATING_FREEZING_ALARM, value, now);
            case "reheatingOverheatAlarm" -> publishSwitch(CHANNEL_REHEATING_OVERHEAT_ALARM, value, now);
            case "irSensorFailure" -> publishSwitch(CHANNEL_IR_SENSOR_FAILURE, value, now);
            case "supplyFanFailure" -> publishSwitch(CHANNEL_SUPPLY_FAN_FAILURE, value, now);
            case "extractFanFailure" -> publishSwitch(CHANNEL_EXTRACT_FAN_FAILURE, value, now);
            case "temperatureDeviationFailure" -> publishSwitch(CHANNEL_TEMP_DEVIATION_FAILURE, value, now);
            case "efficiencyAlarm" -> publishSwitch(CHANNEL_EFFICIENCY_ALARM, value, now);
            case "filterGuardAlarm" -> publishSwitch(CHANNEL_FILTER_GUARD_ALARM, value, now);
            case "serviceReminder" -> publishSwitch(CHANNEL_SERVICE_REMINDER, value, now);
            case "temperatureFailure" -> publishSwitch(CHANNEL_TEMP_FAILURE, value, now);

            // Settings
            case "reheatingSetpoint" -> publishQuantity(CHANNEL_REHEATING_SETPOINT, value, SIUnits.CELSIUS, now);
            case "reheatingEnabled" -> publishSwitch(CHANNEL_REHEATING_ENABLED, value, now);
            case "preheatingSetpoint" -> publishQuantity(CHANNEL_PREHEATING_SETPOINT, value, SIUnits.CELSIUS, now);
            case "summerCoolingSetpoint" ->
                publishQuantity(CHANNEL_SUMMER_COOLING_SETPOINT, value, SIUnits.CELSIUS, now);
            case "summerCoolingOutdoorLimit" ->
                publishQuantity(CHANNEL_SUMMER_COOLING_OUTDOOR_LIMIT, value, SIUnits.CELSIUS, now);
            case "summerCoolingIndoorLimit" ->
                publishQuantity(CHANNEL_SUMMER_COOLING_INDOOR_LIMIT, value, SIUnits.CELSIUS, now);
            case "supplyTempMin" -> publishQuantity(CHANNEL_SUPPLY_TEMP_MIN, value, SIUnits.CELSIUS, now);
            case "supplyTempMax" -> publishQuantity(CHANNEL_SUPPLY_TEMP_MAX, value, SIUnits.CELSIUS, now);
            case "roomTempMin" -> publishQuantity(CHANNEL_ROOM_TEMP_MIN, value, SIUnits.CELSIUS, now);
            case "roomTempMax" -> publishQuantity(CHANNEL_ROOM_TEMP_MAX, value, SIUnits.CELSIUS, now);
            case "afterheatingSetpointSupplyAirRegulated" ->
                publishQuantity(CHANNEL_AFTERHEATING_SETPOINT_SUPPLY, value, SIUnits.CELSIUS, now);
            case "afterheatingSetpointRoomRegulated" ->
                publishQuantity(CHANNEL_AFTERHEATING_SETPOINT_ROOM, value, SIUnits.CELSIUS, now);
            case "awayFanSpeed" -> publishNumber(CHANNEL_AWAY_FAN_SPEED, value, now);
            case "homeFanSpeed" -> publishNumber(CHANNEL_HOME_FAN_SPEED, value, now);
            case "boostFanSpeed" -> publishNumber(CHANNEL_BOOST_FAN_SPEED, value, now);
            case "supplyFanSpeedSteps" ->
                publishState(CHANNEL_SUPPLY_FAN_SPEED_STEPS, new StringType(value.toString()), now);
            case "extractFanSpeedSteps" ->
                publishState(CHANNEL_EXTRACT_FAN_SPEED_STEPS, new StringType(value.toString()), now);
            case "boostEnabled" -> publishSwitch(CHANNEL_BOOST_ENABLED, value, now);
            case "clockEnabled" -> publishSwitch(CHANNEL_CLOCK_ENABLED, value, now);
            case "weeklyClockEnabled" -> publishSwitch(CHANNEL_WEEKLY_CLOCK_ENABLED, value, now);
            case "serviceReminderEnabled" -> publishSwitch(CHANNEL_SERVICE_REMINDER_ENABLED, value, now);
            case "serviceReminderIntervalMonths" -> publishNumber(CHANNEL_SERVICE_REMINDER_INTERVAL, value, now);
            case "unitWeekday" -> publishNumber(CHANNEL_UNIT_WEEKDAY, value, now);
            case "unitTime" -> publishState(CHANNEL_UNIT_TIME, new StringType(value.toString()), now);

            // Diagnostics
            case "supply24V" -> publishQuantity(CHANNEL_SUPPLY_24V, value, Units.VOLT, now);
            case "supply5V" -> publishQuantity(CHANNEL_SUPPLY_5V, value, Units.VOLT, now);
            case "dccTemp" -> publishQuantity(CHANNEL_DCC_TEMP, value, SIUnits.CELSIUS, now);
            case "sensorFaultMask" -> publishNumber(CHANNEL_SENSOR_FAULT_MASK, value, now);

            default -> logger.trace("Unmapped decoded key '{}'", key);
        }
    }

    private void updatePropertyIfChanged(String propertyName, String value) {
        if (!value.equals(thing.getProperties().get(propertyName))) {
            logger.debug("Updating Thing property {}={}", propertyName, value);
            updateProperty(propertyName, value);
        }
    }

    private void publishNumber(String channelId, Object value, long now) {
        publishState(channelId, new DecimalType(((Number) value).doubleValue()), now);
    }

    private void publishSwitch(String channelId, Object value, long now) {
        publishState(channelId, OnOffType.from((Boolean) value), now);
    }

    private void publishQuantity(String channelId, Object value, javax.measure.Unit<?> unit, long now) {
        publishState(channelId, new QuantityType<>((Number) value, unit), now);
    }

    private void publishState(String channelId, State state, long now) {
        CachedState prev = stateCache.get(channelId);
        boolean shouldPublish = prev == null || !prev.state().equals(state);
        if (!shouldPublish && config.refreshInterval > 0) {
            shouldPublish = (now - prev.updatedNanos()) >= TimeUnit.SECONDS.toNanos(config.refreshInterval);
        }
        if (shouldPublish) {
            logger.trace("Updating channel {} -> {}", channelId, state);
            stateCache.put(channelId, new CachedState(state, now));
            updateState(channelId, state);
        }
    }

    private static String formatOperatingMode(int code) {
        OperatingMode mode = OperatingMode.fromCode(code);
        return mode != null ? mode.name() : String.valueOf(code);
    }
}
