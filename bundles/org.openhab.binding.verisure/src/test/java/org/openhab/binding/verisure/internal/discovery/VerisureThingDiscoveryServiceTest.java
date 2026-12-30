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
package org.openhab.binding.verisure.internal.discovery;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.verisure.internal.VerisureBindingConstants.*;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.verisure.internal.VerisureSession;
import org.openhab.binding.verisure.internal.dto.VerisureAlarmsDTO;
import org.openhab.binding.verisure.internal.dto.VerisureSmartLocksDTO;
import org.openhab.binding.verisure.internal.dto.VerisureThingDTO;
import org.openhab.binding.verisure.internal.handler.VerisureBridgeHandler;
import org.openhab.core.config.discovery.DiscoveryListener;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;

/**
 * Unit tests for {@link VerisureThingDiscoveryService}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class VerisureThingDiscoveryServiceTest {

    @Test
    public void buildDiscoveryLabelFormatsHumanReadableLabels() {
        assertEquals("Verisure SmartLock - Front Door (Home)",
                VerisureThingDiscoveryService.buildDiscoveryLabel(THING_TYPE_SMARTLOCK, "Front Door", "Home", "SL 1"));
        assertEquals("Verisure Smoke Detector - Hallway",
                VerisureThingDiscoveryService.buildDiscoveryLabel(THING_TYPE_SMOKEDETECTOR, "Hallway", null, "SM 1"));
        assertEquals("Verisure Alarm - Home",
                VerisureThingDiscoveryService.buildDiscoveryLabel(THING_TYPE_ALARM, null, "Home", "alarm123"));
        assertEquals("Verisure Gateway (GW1)",
                VerisureThingDiscoveryService.buildDiscoveryLabel(THING_TYPE_GATEWAY, null, null, "GW1"));
        assertEquals("Verisure customType (DEV1)", VerisureThingDiscoveryService
                .buildDiscoveryLabel(new ThingTypeUID(BINDING_ID, "customType"), "", " ", "DEV1"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void backgroundDiscoveryRegistersPushListenerPublishesThingsAndUnregistersOnStopAndDispose()
            throws Exception {
        ThingUID bridgeUID = new ThingUID("verisure:bridge:home");
        VerisureBridgeHandler bridgeHandler = mock(VerisureBridgeHandler.class);
        VerisureSession session = mock(VerisureSession.class);
        when(bridgeHandler.getUID()).thenReturn(bridgeUID);
        when(bridgeHandler.getSession()).thenReturn(session);

        VerisureAlarmsDTO cachedAlarm = new VerisureAlarmsDTO();
        cachedAlarm.setDeviceId("alarm123");
        cachedAlarm.setSiteName("Home");
        when(session.getVerisureThings()).thenReturn(List.of(cachedAlarm));

        VerisureThingDiscoveryService discoveryService = new VerisureThingDiscoveryService();
        discoveryService.setThingHandler(bridgeHandler);

        List<DiscoveryResult> discovered = new CopyOnWriteArrayList<>();
        CountDownLatch firstDiscovered = new CountDownLatch(1);
        CountDownLatch secondDiscovered = new CountDownLatch(2);
        DiscoveryListener listener = mock(DiscoveryListener.class);
        doAnswer(invocation -> {
            discovered.add(invocation.getArgument(1, DiscoveryResult.class));
            firstDiscovered.countDown();
            secondDiscovered.countDown();
            return null;
        }).when(listener).thingDiscovered(eq(discoveryService), any(DiscoveryResult.class));
        discoveryService.addDiscoveryListener(listener);

        // initialize() automatically starts background discovery because backgroundDiscoveryEnabledByDefault=true
        discoveryService.initialize();

        ArgumentCaptor<Consumer<VerisureThingDTO>> captor = ArgumentCaptor.forClass(Consumer.class);
        verify(bridgeHandler).setDiscoveryListener(captor.capture());
        Consumer<VerisureThingDTO> pushListener = captor.getValue();
        assertNotNull(pushListener);

        // Cached alarm was discovered immediately
        assertTrue(firstDiscovered.await(5, TimeUnit.SECONDS));
        assertEquals(1, discovered.size());
        assertEquals("Verisure Alarm - Home", discovered.get(0).getLabel());

        // Simulate a newly arriving SmartLock pushed from VerisureSession
        VerisureSmartLocksDTO pushedLock = new VerisureSmartLocksDTO();
        pushedLock.setDeviceId("SL 1234");
        pushedLock.setLocation("Front Door");
        pushedLock.setSiteName("Home");
        pushListener.accept(pushedLock);

        assertTrue(secondDiscovered.await(5, TimeUnit.SECONDS));
        assertEquals(2, discovered.size());
        assertEquals("Verisure SmartLock - Front Door (Home)", discovered.get(1).getLabel());
        assertEquals(new ThingUID(THING_TYPE_SMARTLOCK, bridgeUID, "SL1234"), discovered.get(1).getThingUID());

        discoveryService.stopBackgroundDiscovery();
        verify(bridgeHandler).setDiscoveryListener(null);

        discoveryService.dispose();
        verify(bridgeHandler, atLeast(2)).setDiscoveryListener(null);
    }
}
