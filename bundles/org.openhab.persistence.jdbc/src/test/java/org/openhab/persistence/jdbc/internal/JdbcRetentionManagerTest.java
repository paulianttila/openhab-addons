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
package org.openhab.persistence.jdbc.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.knowm.yank.Yank;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.io.console.Console;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.library.items.NumberItem;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.persistence.PersistenceServiceRegistry;
import org.openhab.persistence.jdbc.internal.JdbcRetentionManager.PruneResult;
import org.openhab.persistence.jdbc.internal.console.JdbcCommandExtension;
import org.openhab.persistence.jdbc.internal.db.JdbcBaseDAO.TableTimeRange;
import org.openhab.persistence.jdbc.internal.exceptions.JdbcException;
import org.osgi.framework.BundleContext;

/**
 * Tests for {@link JdbcRetentionManager}, {@link JdbcConfiguration} retention parameters, and
 * {@link JdbcCommandExtension} prune commands against both H2 and SQLite databases.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class JdbcRetentionManagerTest {

    @TempDir
    private @NonNullByDefault({}) Path tempDir;

    private @NonNullByDefault({}) JdbcPersistenceService service;

    @AfterEach
    void tearDown() {
        if (service != null) {
            service.deactivate(0);
        }
        Yank.releaseDefaultConnectionPool();
    }

    private JdbcPersistenceService startService(String dbType, Map<Object, Object> extraConfig) {
        ItemRegistry itemRegistry = mock(ItemRegistry.class);
        TimeZoneProvider timeZoneProvider = mock(TimeZoneProvider.class);
        when(timeZoneProvider.getTimeZone()).thenReturn(ZoneId.systemDefault());

        service = new JdbcPersistenceService(itemRegistry, timeZoneProvider);

        Map<Object, Object> config = new HashMap<>();
        if ("h2".equals(dbType)) {
            config.put("url", "jdbc:h2:" + tempDir.resolve("testH2").toAbsolutePath() + ";NON_KEYWORDS=VALUE");
        } else if ("sqlite".equals(dbType)) {
            config.put("url", "jdbc:sqlite:" + tempDir.resolve("testSqlite.db").toAbsolutePath());
            config.put("maximumPoolSize", "1");
        } else {
            throw new IllegalArgumentException("Unsupported test dbType: " + dbType);
        }
        config.put("user", "sa");
        config.put("password", "");
        config.putAll(extraConfig);

        service.activate(mock(BundleContext.class), config);
        return service;
    }

    private void insertRows(NumberItem item, List<ZonedDateTime> timestamps) throws JdbcException {
        int val = 1;
        for (ZonedDateTime ts : timestamps) {
            service.storeItemValue(item, new DecimalType(val++), ts, null);
        }
    }

    @Test
    void configurationParsesTypedAndStringRetentionParameters() {
        Map<Object, Object> typedConfig = new HashMap<>();
        typedConfig.put("url", "jdbc:h2:./cfgtest1");
        typedConfig.put("retentionDays", Integer.valueOf(30));
        typedConfig.put("retentionKeepLastValue", Boolean.FALSE);
        typedConfig.put("retentionIntervalHours", Integer.valueOf(12));
        typedConfig.put("retentionBatchSize", Integer.valueOf(500));
        typedConfig.put("retentionMaxRowsPerRun", Integer.valueOf(10000));
        typedConfig.put("retentionMaxDurationSeconds", Integer.valueOf(120));
        typedConfig.put("retentionBatchPauseMs", Integer.valueOf(25));

        JdbcConfiguration conf = new JdbcConfiguration(typedConfig);
        assertEquals(30, conf.getRetentionDays());
        assertFalse(conf.isRetentionKeepLastValue());
        assertEquals(12, conf.getRetentionIntervalHours());
        assertEquals(500, conf.getRetentionBatchSize());
        assertEquals(10000, conf.getRetentionMaxRowsPerRun());
        assertEquals(120, conf.getRetentionMaxDurationSeconds());
        assertEquals(25, conf.getRetentionBatchPauseMs());

        Map<Object, Object> invalidConfig = new HashMap<>();
        invalidConfig.put("url", "jdbc:h2:./cfgtest2");
        invalidConfig.put("retentionDays", "-5");
        invalidConfig.put("retentionIntervalHours", "0");
        invalidConfig.put("retentionBatchSize", "10");
        invalidConfig.put("retentionMaxRowsPerRun", "not-a-number");

        JdbcConfiguration fallback = new JdbcConfiguration(invalidConfig);
        assertEquals(0, fallback.getRetentionDays());
        assertTrue(fallback.isRetentionKeepLastValue());
        assertEquals(1, fallback.getRetentionIntervalHours());
        assertEquals(100, fallback.getRetentionBatchSize());
        assertEquals(0, fallback.getRetentionMaxRowsPerRun());
        assertEquals(300, fallback.getRetentionMaxDurationSeconds());
        assertEquals(50, fallback.getRetentionBatchPauseMs());
    }

    @ParameterizedTest
    @ValueSource(strings = { "h2", "sqlite" })
    void prunesExpiredRowsAndPreservesRecentRows(String dbType) throws Exception {
        startService(dbType, Map.of("retentionBatchPauseMs", 0));
        NumberItem item = new NumberItem("TempSensor");

        ZonedDateTime now = ZonedDateTime.now(ZoneId.systemDefault());
        List<ZonedDateTime> timestamps = new ArrayList<>();
        // 15 expired rows (40 days ago)
        for (int i = 0; i < 15; i++) {
            timestamps.add(now.minusDays(40).plusMinutes(i));
        }
        // 5 recent rows (5 days ago)
        for (int i = 0; i < 5; i++) {
            timestamps.add(now.minusDays(5).plusMinutes(i));
        }
        insertRows(item, timestamps);

        String table = service.getItemNameToTableNameMap().get("TempSensor");
        assertNotNull(table);
        assertEquals(20L, service.getRowCount(table));

        // Dry run counts 15 without deleting
        PruneResult dryRun = service.prune(null, 30, true);
        assertTrue(dryRun.dryRun());
        assertEquals(15L, dryRun.rowsAffected());
        assertEquals(20L, service.getRowCount(table));

        // Real prune deletes 15 and leaves 5 recent rows
        PruneResult actual = service.prune(null, 30, false);
        assertFalse(actual.dryRun());
        assertEquals(15L, actual.rowsAffected());
        assertEquals(1, actual.tablesPruned());
        assertEquals(5L, service.getRowCount(table));
    }

    @ParameterizedTest
    @ValueSource(strings = { "h2", "sqlite" })
    void keepLastValuePreservesExactNewestSubSecondRow(String dbType) throws Exception {
        startService(dbType, Map.of("retentionBatchPauseMs", 0));
        NumberItem item = new NumberItem("RareSensor");

        // All rows older than 30 days, with two rows in the same second (.100 and .500)
        ZonedDateTime base = ZonedDateTime.now(ZoneId.systemDefault()).minusDays(60).truncatedTo(ChronoUnit.SECONDS);
        ZonedDateTime newest = base.plusNanos(500_000_000L);
        insertRows(item, List.of(base.minusHours(1), base.plusNanos(100_000_000L), newest));

        String table = service.getItemNameToTableNameMap().get("RareSensor");
        assertNotNull(table);
        assertEquals(3L, service.getRowCount(table));

        // keepLastValue=true keeps the newest row (.500)
        PruneResult kept = service.getRetentionManager().pruneManual("RareSensor", 30, true, false);
        assertEquals(2L, kept.rowsAffected());
        assertEquals(1L, service.getRowCount(table));
        TableTimeRange remaining = service.conf.getDBDAO().doGetTableTimeRange(table).orElseThrow();
        assertEquals(newest.toInstant().truncatedTo(ChronoUnit.MILLIS),
                remaining.maxInstant().truncatedTo(ChronoUnit.MILLIS));

        // keepLastValue=false deletes even that last expired row
        PruneResult removedAll = service.getRetentionManager().pruneManual("RareSensor", 30, false, false);
        assertEquals(1L, removedAll.rowsAffected());
        assertEquals(0L, service.getRowCount(table));
    }

    @ParameterizedTest
    @ValueSource(strings = { "h2", "sqlite" })
    void batchedPruningWithBudgetTriggersAutomaticCatchUpAndReturnsToNormalInterval(String dbType) throws Exception {
        startService(dbType, Map.of("retentionDays", 30, "retentionIntervalHours", 24, "retentionBatchSize", 100,
                "retentionMaxRowsPerRun", 120, "retentionBatchPauseMs", 0));

        NumberItem itemA = new NumberItem("SensorA");
        NumberItem itemB = new NumberItem("SensorB");
        ZonedDateTime oldBase = ZonedDateTime.now(ZoneId.systemDefault()).minusDays(45);
        ZonedDateTime recent = ZonedDateTime.now(ZoneId.systemDefault()).minusDays(1);

        List<ZonedDateTime> tsA = new ArrayList<>();
        List<ZonedDateTime> tsB = new ArrayList<>();
        for (int i = 0; i < 125; i++) {
            tsA.add(oldBase.plusSeconds(i));
            tsB.add(oldBase.plusSeconds(i));
        }
        tsA.add(recent);
        tsB.add(recent);
        insertRows(itemA, tsA);
        insertRows(itemB, tsB);

        JdbcRetentionManager manager = service.getRetentionManager();

        // Pass 1: hits 120-row budget -> schedules 15-minute catch-up
        PruneResult pass1 = manager.runScheduledOnce();
        assertEquals(120L, pass1.rowsAffected());
        assertTrue(pass1.budgetReached());
        assertEquals(JdbcRetentionManager.CATCHUP_COOLDOWN_MINUTES, manager.getLastScheduledDelayMinutes());

        // Pass 2: resumes round-robin -> hits 120-row budget -> schedules 15-minute catch-up
        PruneResult pass2 = manager.runScheduledOnce();
        assertEquals(120L, pass2.rowsAffected());
        assertTrue(pass2.budgetReached());
        assertEquals(JdbcRetentionManager.CATCHUP_COOLDOWN_MINUTES, manager.getLastScheduledDelayMinutes());

        // Pass 3: deletes remaining 10 expired rows -> returns to normal 24h (1440 min) interval
        PruneResult pass3 = manager.runScheduledOnce();
        assertEquals(10L, pass3.rowsAffected());
        assertFalse(pass3.budgetReached());
        assertEquals(24L * 60L, manager.getLastScheduledDelayMinutes());

        String tableA = service.getItemNameToTableNameMap().get("SensorA");
        String tableB = service.getItemNameToTableNameMap().get("SensorB");
        assertNotNull(tableA);
        assertNotNull(tableB);
        assertEquals(1L, service.getRowCount(tableA));
        assertEquals(1L, service.getRowCount(tableB));
    }

    @ParameterizedTest
    @ValueSource(strings = { "h2", "sqlite" })
    void concurrentStoreDuringPruningSucceedsWithoutDataLoss(String dbType) throws Exception {
        startService(dbType, Map.of("retentionBatchSize", 100, "retentionBatchPauseMs", 5));

        NumberItem item = new NumberItem("ConcurrentSensor");
        ZonedDateTime oldBase = ZonedDateTime.now(ZoneId.systemDefault()).minusDays(50);
        List<ZonedDateTime> oldTs = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            oldTs.add(oldBase.plusSeconds(i));
        }
        insertRows(item, oldTs);

        CountDownLatch pruneDone = new CountDownLatch(1);
        AtomicReference<@Nullable Throwable> error = new AtomicReference<>();

        Thread pruner = new Thread(() -> {
            try {
                service.prune("ConcurrentSensor", 30, false);
            } catch (Throwable t) {
                error.set(t);
            } finally {
                pruneDone.countDown();
            }
        });
        pruner.start();

        ZonedDateTime liveBase = ZonedDateTime.now(ZoneId.systemDefault());
        for (int i = 0; i < 20; i++) {
            service.storeItemValue(item, new DecimalType(1000 + i), liveBase.plusSeconds(i), null);
            Thread.sleep(2);
        }

        assertTrue(pruneDone.await(15, TimeUnit.SECONDS));
        assertNull(error.get(), () -> "Unexpected error during concurrent prune: " + error.get());

        String table = service.getItemNameToTableNameMap().get("ConcurrentSensor");
        if (table == null) {
            throw new AssertionError("Expected table for ConcurrentSensor");
        }
        assertTrue(service.getRowCount(table) >= 20L, "All 20 newly stored rows must remain intact");
    }

    @Test
    void consolePruneCommandIsDryRunByDefaultAndRequiresForceToDelete() throws Exception {
        startService("h2", Map.of("retentionBatchPauseMs", 0));
        NumberItem item = new NumberItem("ConsoleItem");

        ZonedDateTime now = ZonedDateTime.now(ZoneId.systemDefault());
        insertRows(item, List.of(now.minusDays(40), now.minusDays(39), now.minusDays(1)));

        PersistenceServiceRegistry registry = mock(PersistenceServiceRegistry.class);
        when(registry.getAll()).thenReturn(java.util.Set.of(service));
        JdbcCommandExtension cmd = new JdbcCommandExtension(registry);

        List<String> dryOutput = new ArrayList<>();
        Console dryConsole = mock(Console.class);
        doAnswer(inv -> {
            dryOutput.add(inv.getArgument(0));
            return null;
        }).when(dryConsole).println(anyString());

        // Default: dry run
        cmd.execute(new String[] { "prune", "30" }, dryConsole);
        assertTrue(dryOutput.stream().anyMatch(line -> line.contains("Dry run: 2 row(s)") && line.contains("force")));
        String table = service.getItemNameToTableNameMap().get("ConsoleItem");
        assertNotNull(table);
        assertEquals(3L, service.getRowCount(table));

        // Explicit force: actually deletes
        List<String> forceOutput = new ArrayList<>();
        Console forceConsole = mock(Console.class);
        doAnswer(inv -> {
            forceOutput.add(inv.getArgument(0));
            return null;
        }).when(forceConsole).println(anyString());

        cmd.execute(new String[] { "prune", "ConsoleItem", "30", "force" }, forceConsole);
        assertTrue(forceOutput.stream().anyMatch(line -> line.contains("Deleted 2 row(s)")));
        assertEquals(1L, service.getRowCount(table));

        // Unknown item
        List<String> unknownOutput = new ArrayList<>();
        Console unknownConsole = mock(Console.class);
        doAnswer(inv -> {
            unknownOutput.add(inv.getArgument(0));
            return null;
        }).when(unknownConsole).println(anyString());
        cmd.execute(new String[] { "prune", "NoSuchItem", "30" }, unknownConsole);
        assertTrue(unknownOutput.stream().anyMatch(line -> line.contains("Table not found")));
    }

    @Test
    void disabledRetentionDoesNotScheduleAndEmptyTableSkipsCleanly() throws Exception {
        startService("h2", Map.of("retentionDays", 0));
        assertEquals(-1L, service.getRetentionManager().getLastScheduledDelayMinutes());

        // Clock sanity guard (huge retentionDays pushing cutoff before 2000-01-01)
        PruneResult sanity = service.prune(null, 50_000, true);
        assertEquals(0L, sanity.rowsAffected());
        assertEquals(0, sanity.tablesScanned());
        assertTrue(Instant.now().isAfter(Instant.parse("2000-01-01T00:00:00Z")));
    }
}
