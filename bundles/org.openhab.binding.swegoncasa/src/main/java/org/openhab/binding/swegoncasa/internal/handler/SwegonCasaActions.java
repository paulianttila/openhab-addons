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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.automation.annotation.ActionInput;
import org.openhab.core.automation.annotation.RuleAction;
import org.openhab.core.thing.binding.ThingActions;
import org.openhab.core.thing.binding.ThingActionsScope;
import org.openhab.core.thing.binding.ThingHandler;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ServiceScope;

/**
 * Thing Actions for controlling a Swegon Casa ventilation unit from rules.
 *
 * @author Pauli Anttila - Initial contribution
 */
@Component(scope = ServiceScope.PROTOTYPE, service = SwegonCasaActions.class)
@ThingActionsScope(name = "swegoncasa")
@NonNullByDefault
public class SwegonCasaActions implements ThingActions {

    private @Nullable SwegonCasaHandler handler;

    @Override
    public void setThingHandler(@Nullable ThingHandler handler) {
        if (handler instanceof SwegonCasaHandler swegonHandler) {
            this.handler = swegonHandler;
        }
    }

    @Override
    public @Nullable ThingHandler getThingHandler() {
        return handler;
    }

    @RuleAction(label = "Synchronize Clock", description = "Synchronizes the Swegon Casa unit clock to openHAB's current local time.")
    public void syncClock() {
        SwegonCasaHandler h = handler;
        if (h != null) {
            h.syncClock();
        }
    }

    public static void syncClock(ThingActions actions) {
        ((SwegonCasaActions) actions).syncClock();
    }

    @RuleAction(label = "Set Timed Boost", description = "Activates timed boost for 1-240 minutes, or 0 to cancel boost.")
    public void setBoost(
            @ActionInput(name = "minutes", label = "Minutes", description = "Boost duration in minutes (0 to cancel, 1-240 to activate)") int minutes) {
        SwegonCasaHandler h = handler;
        if (h != null) {
            h.setBoost(minutes);
        }
    }

    public static void setBoost(ThingActions actions, int minutes) {
        ((SwegonCasaActions) actions).setBoost(minutes);
    }

    @RuleAction(label = "Set Operating Mode", description = "Sets the operating mode (AWAY, HOME, or BOOST).")
    public void setOperatingMode(
            @ActionInput(name = "mode", label = "Operating Mode", description = "AWAY, HOME, or BOOST") String mode) {
        SwegonCasaHandler h = handler;
        if (h != null) {
            h.setOperatingMode(mode);
        }
    }

    public static void setOperatingMode(ThingActions actions, String mode) {
        ((SwegonCasaActions) actions).setOperatingMode(mode);
    }

    @RuleAction(label = "Set Fan Speed", description = "Sets the manual fan speed step (1-5).")
    public void setFanSpeed(
            @ActionInput(name = "speed", label = "Fan Speed", description = "Fan speed step (1-5)") int speed) {
        SwegonCasaHandler h = handler;
        if (h != null) {
            h.setFanSpeed(speed);
        }
    }

    public static void setFanSpeed(ThingActions actions, int speed) {
        ((SwegonCasaActions) actions).setFanSpeed(speed);
    }

    @RuleAction(label = "Activate Fireplace Function", description = "Turns the fireplace function ON or OFF.")
    public void activateFireplaceFunction(
            @ActionInput(name = "enabled", label = "Enabled", description = "True to activate, false to deactivate") boolean enabled) {
        SwegonCasaHandler h = handler;
        if (h != null) {
            h.activateFireplaceFunction(enabled);
        }
    }

    public static void activateFireplaceFunction(ThingActions actions, boolean enabled) {
        ((SwegonCasaActions) actions).activateFireplaceFunction(enabled);
    }
}
