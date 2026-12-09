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
package org.openhab.binding.swegoncasa.internal;

import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.thing.ThingTypeUID;

/**
 * Binding-wide constants for the Swegon Casa binding.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public final class SwegonCasaBindingConstants {

    public static final String BINDING_ID = "swegoncasa";

    // Thing Type UIDs
    public static final ThingTypeUID THING_TYPE_UDP = new ThingTypeUID(BINDING_ID, "udp");
    public static final ThingTypeUID THING_TYPE_SERIAL = new ThingTypeUID(BINDING_ID, "serial");
    public static final Set<ThingTypeUID> SUPPORTED_THING_TYPES_UIDS = Set.of(THING_TYPE_UDP, THING_TYPE_SERIAL);

    // Thing Properties
    public static final String PROPERTY_RC_VERSION = "rcVersion";
    public static final String PROPERTY_FST_VERSION = "fstVersion";

    // Channel Group IDs
    public static final String GROUP_CONTROL = "control";
    public static final String GROUP_TEMPERATURE = "temperature";
    public static final String GROUP_VENTILATION = "ventilation";
    public static final String GROUP_STATUS = "status";
    public static final String GROUP_ALARM = "alarm";
    public static final String GROUP_SETTINGS = "settings";
    public static final String GROUP_DIAGNOSTIC = "diagnostic";

    // Control channels
    public static final String CHANNEL_OPERATING_MODE = GROUP_CONTROL + "#operating-mode";
    public static final String CHANNEL_FAN_SPEED = GROUP_CONTROL + "#fan-speed";
    public static final String CHANNEL_BOOST_TIMER = GROUP_CONTROL + "#boost-timer";
    public static final String CHANNEL_BOOST_ACTIVE = GROUP_CONTROL + "#boost-active";
    public static final String CHANNEL_BOOST_TIME_REMAINING = GROUP_CONTROL + "#boost-time-remaining";
    public static final String CHANNEL_FIREPLACE_FUNCTION = GROUP_CONTROL + "#fireplace-function";
    public static final String CHANNEL_UNIT_STATUS = GROUP_CONTROL + "#unit-status";
    public static final String CHANNEL_UNIT_STATE = GROUP_CONTROL + "#unit-state";
    public static final String CHANNEL_DISPLAY_MODE = GROUP_CONTROL + "#display-mode";

    // Temperature channels
    public static final String CHANNEL_OUTDOOR_TEMP = GROUP_TEMPERATURE + "#outdoor";
    public static final String CHANNEL_SUPPLY_TEMP = GROUP_TEMPERATURE + "#supply";
    public static final String CHANNEL_EXTRACT_TEMP = GROUP_TEMPERATURE + "#extract";
    public static final String CHANNEL_SUPPLY_HEATED_TEMP = GROUP_TEMPERATURE + "#supply-heated";
    public static final String CHANNEL_T5_TEMP = GROUP_TEMPERATURE + "#t5";
    public static final String CHANNEL_T6_TEMP = GROUP_TEMPERATURE + "#t6";
    public static final String CHANNEL_T7_TEMP = GROUP_TEMPERATURE + "#t7";
    public static final String CHANNEL_EXHAUST_TEMP = GROUP_TEMPERATURE + "#exhaust";
    public static final String CHANNEL_OUTDOOR_TEMP_PRECISE = GROUP_TEMPERATURE + "#outdoor-precise";
    public static final String CHANNEL_SUPPLY_TEMP_PRECISE = GROUP_TEMPERATURE + "#supply-precise";
    public static final String CHANNEL_EXTRACT_TEMP_PRECISE = GROUP_TEMPERATURE + "#extract-precise";
    public static final String CHANNEL_SUPPLY_HEATED_TEMP_PRECISE = GROUP_TEMPERATURE + "#supply-heated-precise";
    public static final String CHANNEL_T5_TEMP_PRECISE = GROUP_TEMPERATURE + "#t5-precise";
    public static final String CHANNEL_T6_TEMP_PRECISE = GROUP_TEMPERATURE + "#t6-precise";
    public static final String CHANNEL_T7_TEMP_PRECISE = GROUP_TEMPERATURE + "#t7-precise";
    public static final String CHANNEL_EXHAUST_TEMP_PRECISE = GROUP_TEMPERATURE + "#exhaust-precise";

    // Ventilation channels
    public static final String CHANNEL_SUPPLY_FAN_SPEED = GROUP_VENTILATION + "#supply-fan-speed";
    public static final String CHANNEL_EXTRACT_FAN_SPEED = GROUP_VENTILATION + "#extract-fan-speed";
    public static final String CHANNEL_EFFICIENCY = GROUP_VENTILATION + "#efficiency";
    public static final String CHANNEL_CALC_SUPPLY_EFFICIENCY = GROUP_VENTILATION + "#calc-supply-efficiency";
    public static final String CHANNEL_CALC_EXTRACT_EFFICIENCY = GROUP_VENTILATION + "#calc-extract-efficiency";
    public static final String CHANNEL_HUMIDITY = GROUP_VENTILATION + "#humidity";
    public static final String CHANNEL_CO2 = GROUP_VENTILATION + "#co2";
    public static final String CHANNEL_SUPPLY_FAN_VIRTUAL_SPEED = GROUP_VENTILATION + "#supply-fan-virtual-speed";
    public static final String CHANNEL_EXTRACT_FAN_VIRTUAL_SPEED = GROUP_VENTILATION + "#extract-fan-virtual-speed";

    // Status channels
    public static final String CHANNEL_HEATING = GROUP_STATUS + "#heating";
    public static final String CHANNEL_COOLING = GROUP_STATUS + "#cooling";
    public static final String CHANNEL_BYPASS = GROUP_STATUS + "#bypass";
    public static final String CHANNEL_FREEZE_PROTECTION = GROUP_STATUS + "#freeze-protection";
    public static final String CHANNEL_PREHEATING = GROUP_STATUS + "#preheating";
    public static final String CHANNEL_CHILLING = GROUP_STATUS + "#chilling";
    public static final String CHANNEL_PREHEATER_OVERHEAT = GROUP_STATUS + "#preheater-overheat";
    public static final String CHANNEL_REHEATING = GROUP_STATUS + "#reheating";
    public static final String CHANNEL_UNDERPRESSURE_COMPENSATION = GROUP_STATUS + "#underpressure-compensation";
    public static final String CHANNEL_EXTERNAL_BOOST = GROUP_STATUS + "#external-boost";
    public static final String CHANNEL_HUMIDITY_BOOST = GROUP_STATUS + "#humidity-boost";
    public static final String CHANNEL_CO2_BOOST = GROUP_STATUS + "#co2-boost";
    public static final String CHANNEL_DEFROSTING = GROUP_STATUS + "#defrosting";
    public static final String CHANNEL_DEFROST_STARTER_MODE = GROUP_STATUS + "#defrost-starter-mode";
    public static final String CHANNEL_TF_STOP = GROUP_STATUS + "#tf-stop";
    public static final String CHANNEL_EXTERNAL_BOOST_FUNCTION = GROUP_STATUS + "#external-boost-function";
    public static final String CHANNEL_EXTERNAL_FIREPLACE_FUNCTION = GROUP_STATUS + "#external-fireplace-function";
    public static final String CHANNEL_FILTER_GUARD = GROUP_STATUS + "#filter-guard";
    public static final String CHANNEL_IR_FREEZE_PROTECTION = GROUP_STATUS + "#ir-freeze-protection";
    public static final String CHANNEL_EMERGENCY_STOP = GROUP_STATUS + "#emergency-stop";

    // Alarm channels
    public static final String CHANNEL_REHEATING_FREEZING_ALARM = GROUP_ALARM + "#reheating-freezing";
    public static final String CHANNEL_REHEATING_OVERHEAT_ALARM = GROUP_ALARM + "#reheating-overheat";
    public static final String CHANNEL_IR_SENSOR_FAILURE = GROUP_ALARM + "#ir-sensor-failure";
    public static final String CHANNEL_SUPPLY_FAN_FAILURE = GROUP_ALARM + "#supply-fan-failure";
    public static final String CHANNEL_EXTRACT_FAN_FAILURE = GROUP_ALARM + "#extract-fan-failure";
    public static final String CHANNEL_TEMP_DEVIATION_FAILURE = GROUP_ALARM + "#temperature-deviation-failure";
    public static final String CHANNEL_EFFICIENCY_ALARM = GROUP_ALARM + "#efficiency-alarm";
    public static final String CHANNEL_FILTER_GUARD_ALARM = GROUP_ALARM + "#filter-guard-alarm";
    public static final String CHANNEL_SERVICE_REMINDER = GROUP_ALARM + "#service-reminder";
    public static final String CHANNEL_TEMP_FAILURE = GROUP_ALARM + "#temperature-failure";

    // Settings channels
    public static final String CHANNEL_REHEATING_SETPOINT = GROUP_SETTINGS + "#reheating-setpoint";
    public static final String CHANNEL_REHEATING_ENABLED = GROUP_SETTINGS + "#reheating-enabled";
    public static final String CHANNEL_PREHEATING_SETPOINT = GROUP_SETTINGS + "#preheating-setpoint";
    public static final String CHANNEL_SUMMER_COOLING_SETPOINT = GROUP_SETTINGS + "#summer-cooling-setpoint";
    public static final String CHANNEL_SUMMER_COOLING_OUTDOOR_LIMIT = GROUP_SETTINGS + "#summer-cooling-outdoor-limit";
    public static final String CHANNEL_SUMMER_COOLING_INDOOR_LIMIT = GROUP_SETTINGS + "#summer-cooling-indoor-limit";
    public static final String CHANNEL_SUPPLY_TEMP_MIN = GROUP_SETTINGS + "#supply-temp-min";
    public static final String CHANNEL_SUPPLY_TEMP_MAX = GROUP_SETTINGS + "#supply-temp-max";
    public static final String CHANNEL_ROOM_TEMP_MIN = GROUP_SETTINGS + "#room-temp-min";
    public static final String CHANNEL_ROOM_TEMP_MAX = GROUP_SETTINGS + "#room-temp-max";
    public static final String CHANNEL_AFTERHEATING_SETPOINT_SUPPLY = GROUP_SETTINGS + "#afterheating-setpoint-supply";
    public static final String CHANNEL_AFTERHEATING_SETPOINT_ROOM = GROUP_SETTINGS + "#afterheating-setpoint-room";
    public static final String CHANNEL_AWAY_FAN_SPEED = GROUP_SETTINGS + "#away-fan-speed";
    public static final String CHANNEL_HOME_FAN_SPEED = GROUP_SETTINGS + "#home-fan-speed";
    public static final String CHANNEL_BOOST_FAN_SPEED = GROUP_SETTINGS + "#boost-fan-speed";
    public static final String CHANNEL_SUPPLY_FAN_SPEED_STEPS = GROUP_SETTINGS + "#supply-fan-speed-steps";
    public static final String CHANNEL_EXTRACT_FAN_SPEED_STEPS = GROUP_SETTINGS + "#extract-fan-speed-steps";
    public static final String CHANNEL_BOOST_ENABLED = GROUP_SETTINGS + "#boost-enabled";
    public static final String CHANNEL_CLOCK_ENABLED = GROUP_SETTINGS + "#clock-enabled";
    public static final String CHANNEL_WEEKLY_CLOCK_ENABLED = GROUP_SETTINGS + "#weekly-clock-enabled";
    public static final String CHANNEL_SERVICE_REMINDER_ENABLED = GROUP_SETTINGS + "#service-reminder-enabled";
    public static final String CHANNEL_SERVICE_REMINDER_INTERVAL = GROUP_SETTINGS + "#service-reminder-interval";
    public static final String CHANNEL_UNIT_WEEKDAY = GROUP_SETTINGS + "#unit-weekday";
    public static final String CHANNEL_UNIT_TIME = GROUP_SETTINGS + "#unit-time";

    // Diagnostic channels
    public static final String CHANNEL_SUPPLY_24V = GROUP_DIAGNOSTIC + "#supply-24v";
    public static final String CHANNEL_SUPPLY_5V = GROUP_DIAGNOSTIC + "#supply-5v";
    public static final String CHANNEL_DCC_TEMP = GROUP_DIAGNOSTIC + "#dcc-temp";
    public static final String CHANNEL_SENSOR_FAULT_MASK = GROUP_DIAGNOSTIC + "#sensor-fault-mask";

    private SwegonCasaBindingConstants() {
    }
}
