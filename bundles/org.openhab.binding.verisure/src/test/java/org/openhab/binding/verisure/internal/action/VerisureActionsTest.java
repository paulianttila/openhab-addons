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
package org.openhab.binding.verisure.internal.action;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.verisure.internal.handler.VerisureAlarmThingHandler;
import org.openhab.binding.verisure.internal.handler.VerisureBridgeHandler;
import org.openhab.binding.verisure.internal.handler.VerisureSmartLockThingHandler;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;

/**
 * Unit tests for Verisure Thing Actions ({@link VerisureBridgeActions}, {@link VerisureAlarmActions},
 * {@link VerisureSmartLockActions}).
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class VerisureActionsTest {

    @Test
    public void bridgeActionsHandleUnsetHandlerGracefully() {
        VerisureBridgeActions actions = new VerisureBridgeActions();
        assertEquals(Boolean.FALSE, actions.refresh().get("success"));
        assertEquals(Boolean.FALSE, actions.refreshClimateSensors().get("success"));
        assertEquals(Boolean.FALSE, actions.requestMfa().get("success"));
        assertEquals(Boolean.FALSE, actions.submitMfaCode("123456").get("success"));
        assertEquals(Boolean.FALSE, actions.resetAuthentication().get("success"));
    }

    @Test
    public void bridgeActionsDelegateToHandler() {
        VerisureBridgeHandler bridge = mock(VerisureBridgeHandler.class);
        when(bridge.getUID()).thenReturn(new ThingUID("verisure:bridge:home"));
        when(bridge.refreshClimateSensorsNow()).thenReturn(true);
        when(bridge.requestMfa()).thenReturn(true);
        when(bridge.getAuthStatusMessage()).thenReturn("Verification code sent.");
        when(bridge.submitMfaCode("654321")).thenReturn(true);

        VerisureBridgeActions actions = new VerisureBridgeActions();
        actions.setThingHandler(bridge);

        assertEquals(Boolean.TRUE, VerisureBridgeActions.refresh(actions).get("success"));
        verify(bridge).triggerRefreshNow();

        assertEquals(Boolean.TRUE, VerisureBridgeActions.refreshClimateSensors(actions).get("success"));
        verify(bridge).refreshClimateSensorsNow();

        assertEquals(Boolean.TRUE, VerisureBridgeActions.requestMfa(actions).get("success"));
        verify(bridge).requestMfa();

        assertEquals(Boolean.FALSE, VerisureBridgeActions.submitMfaCode(actions, " ").get("success"));
        assertEquals(Boolean.TRUE, VerisureBridgeActions.submitMfaCode(actions, " 654321 ").get("success"));
        verify(bridge).submitMfaCode("654321");

        assertEquals(Boolean.TRUE, VerisureBridgeActions.resetAuthentication(actions).get("success"));
        verify(bridge).resetAuthentication();
    }

    @Test
    public void alarmActionsDelegateAndHandleUnsetHandler() {
        VerisureAlarmActions actions = new VerisureAlarmActions();
        assertEquals(Boolean.FALSE, actions.armAway().get("success"));
        assertEquals(Boolean.FALSE, actions.armHome().get("success"));
        assertEquals(Boolean.FALSE, actions.disarm().get("success"));
        assertEquals(Boolean.FALSE, actions.armCheck().get("success"));

        VerisureAlarmThingHandler alarm = mock(VerisureAlarmThingHandler.class);
        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(new ThingUID("verisure:alarm:home:alarm1"));
        when(alarm.getThing()).thenReturn(thing);
        when(alarm.armAway(null)).thenReturn(Map.of("success", true, "message", "ok"));
        when(alarm.armHome("9999")).thenReturn(Map.of("success", true, "message", "ok"));
        when(alarm.disarm("1234")).thenReturn(Map.of("success", true, "message", "ok"));
        when(alarm.triggerArmCheck()).thenReturn(Map.of("success", true, "message", "Arm check started"));

        actions.setThingHandler(alarm);

        assertEquals(Boolean.TRUE, VerisureAlarmActions.armAway(actions).get("success"));
        assertEquals(Boolean.TRUE, VerisureAlarmActions.armHome(actions, "9999").get("success"));
        assertEquals(Boolean.TRUE, VerisureAlarmActions.disarm(actions, "1234").get("success"));
        assertEquals(Boolean.TRUE, VerisureAlarmActions.armCheck(actions).get("success"));
    }

    @Test
    public void smartLockActionsDelegateAndHandleUnsetHandler() {
        VerisureSmartLockActions actions = new VerisureSmartLockActions();
        assertEquals(Boolean.FALSE, actions.lock().get("success"));
        assertEquals(Boolean.FALSE, actions.unlock().get("success"));

        VerisureSmartLockThingHandler lock = mock(VerisureSmartLockThingHandler.class);
        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(new ThingUID("verisure:smartLock:home:lock1"));
        when(lock.getThing()).thenReturn(thing);
        when(lock.lock(null)).thenReturn(Map.of("success", true, "message", "ok"));
        when(lock.unlock("5678")).thenReturn(Map.of("success", true, "message", "ok"));

        actions.setThingHandler(lock);

        assertEquals(Boolean.TRUE, VerisureSmartLockActions.lock(actions).get("success"));
        assertEquals(Boolean.TRUE, VerisureSmartLockActions.unlock(actions, "5678").get("success"));
    }
}
