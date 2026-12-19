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

import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.persistence.jdbc.internal.db.JdbcBaseDAO;
import org.openhab.persistence.jdbc.internal.db.JdbcBaseDAO.TableTimeRange;
import org.openhab.persistence.jdbc.internal.exceptions.JdbcSQLException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Manages scheduled and manual batched retention pruning for JDBC persistence tables.
 * Runs on a dedicated background scheduler separate from {@link JdbcPersistenceService}'s store executor,
 * with adaptive duty-cycle throttling, per-run time/row budgets, and automatic backlog catch-up.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class JdbcRetentionManager {

    static final long INITIAL_DELAY_MINUTES = 15;
    static final long CATCHUP_COOLDOWN_MINUTES = 15;
    static final long MAX_ADAPTIVE_PAUSE_MS = 2000;
    private static final long STOP_WAIT_SECONDS = 10;
    private static final Instant MIN_VALID_CUTOFF = Instant.parse("2000-01-01T00:00:00Z");

    private final Logger logger = LoggerFactory.getLogger(JdbcRetentionManager.class);

    private final ScheduledExecutorService scheduler = ThreadPoolManager.getScheduledPool("jdbc-retention");
    private final Supplier<JdbcConfiguration> configSupplier;
    private final BooleanSupplier dbAccessibleSupplier;
    private final Supplier<Map<String, String>> tableMapSupplier;
    private final Supplier<ZoneId> timeZoneSupplier;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final ReentrantLock executionLock = new ReentrantLock();

    private volatile boolean stopped;
    private volatile boolean scheduledEnabled;
    private volatile @Nullable Thread activeThread;
    private volatile int nextTableIndex;
    private volatile long lastScheduledDelayMinutes = -1;
    private @Nullable ScheduledFuture<?> scheduledTask;

    public record PruneResult(int tablesScanned, int tablesPruned, long rowsAffected, long durationMs,
            boolean budgetReached, boolean dryRun, boolean keepLastValue, Map<String, Long> perTableCounts) {
    }

    public JdbcRetentionManager(Supplier<JdbcConfiguration> configSupplier, BooleanSupplier dbAccessibleSupplier,
            Supplier<Map<String, String>> tableMapSupplier, Supplier<ZoneId> timeZoneSupplier) {
        this.configSupplier = configSupplier;
        this.dbAccessibleSupplier = dbAccessibleSupplier;
        this.tableMapSupplier = tableMapSupplier;
        this.timeZoneSupplier = timeZoneSupplier;
    }

    public synchronized void start() {
        stopScheduledTask();
        stopped = false;
        JdbcConfiguration conf = configSupplier.get();
        if (conf.getRetentionDays() <= 0) {
            scheduledEnabled = false;
            logger.debug("JDBC::retention: automatic pruning is disabled (retentionDays=0)");
            return;
        }
        scheduledEnabled = true;
        long initialDelayMinutes = Math.min(INITIAL_DELAY_MINUTES,
                TimeUnit.HOURS.toMinutes(conf.getRetentionIntervalHours()));
        scheduleNext(initialDelayMinutes);
        logger.debug(
                "JDBC::retention: scheduled pruning every {}h (first run in {} min, retentionDays={}, keepLastValue={})",
                conf.getRetentionIntervalHours(), initialDelayMinutes, conf.getRetentionDays(),
                conf.isRetentionKeepLastValue());
    }

    public synchronized void stop() {
        stopped = true;
        scheduledEnabled = false;
        stopScheduledTask();
        Thread worker = activeThread;
        if (worker != null) {
            worker.interrupt();
        }
        // Wait briefly for any in-flight batch to finish before caller releases HikariCP pool
        try {
            if (executionLock.tryLock(STOP_WAIT_SECONDS, TimeUnit.SECONDS)) {
                executionLock.unlock();
            } else {
                logger.warn("JDBC::retention: timed out waiting for in-flight pruning task to stop");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public PruneResult pruneManual(@Nullable String itemName, int retentionDays, boolean keepLastValue, boolean dryRun)
            throws JdbcSQLException {
        if (retentionDays <= 0) {
            throw new IllegalArgumentException("retentionDays must be greater than 0");
        }
        if (stopped || !dbAccessibleSupplier.getAsBoolean()) {
            throw new JdbcSQLException("Database is not connected");
        }
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException("A retention pruning operation is already in progress");
        }
        executionLock.lock();
        activeThread = Thread.currentThread();
        try {
            return executePrune(itemName, retentionDays, keepLastValue, dryRun, false);
        } finally {
            activeThread = null;
            executionLock.unlock();
            running.set(false);
        }
    }

    PruneResult runScheduledOnce() {
        if (stopped || !scheduledEnabled) {
            return new PruneResult(0, 0, 0, 0, false, false, true, Map.of());
        }
        JdbcConfiguration conf = configSupplier.get();
        int retentionDays = conf.getRetentionDays();
        if (retentionDays <= 0) {
            return new PruneResult(0, 0, 0, 0, false, false, conf.isRetentionKeepLastValue(), Map.of());
        }
        if (!dbAccessibleSupplier.getAsBoolean()) {
            logger.debug("JDBC::retention: database not accessible, skipping scheduled pruning run");
            rescheduleAfterRun(false, conf);
            return new PruneResult(0, 0, 0, 0, false, false, conf.isRetentionKeepLastValue(), Map.of());
        }
        if (!running.compareAndSet(false, true)) {
            logger.debug("JDBC::retention: pruning already running, skipping overlapping trigger");
            return new PruneResult(0, 0, 0, 0, false, false, conf.isRetentionKeepLastValue(), Map.of());
        }
        executionLock.lock();
        activeThread = Thread.currentThread();
        try {
            PruneResult result = executePrune(null, retentionDays, conf.isRetentionKeepLastValue(), false, true);
            if (result.budgetReached()) {
                logger.info(
                        "JDBC::retention: pruned {} rows across {}/{} tables in {} ms; backlog remaining, scheduling catch-up pass in {} min",
                        result.rowsAffected(), result.tablesPruned(), result.tablesScanned(), result.durationMs(),
                        CATCHUP_COOLDOWN_MINUTES);
            } else if (result.rowsAffected() > 0) {
                logger.info("JDBC::retention: pruned {} rows across {}/{} tables in {} ms", result.rowsAffected(),
                        result.tablesPruned(), result.tablesScanned(), result.durationMs());
            } else {
                logger.debug("JDBC::retention: scanned {} tables in {} ms, no expired rows found",
                        result.tablesScanned(), result.durationMs());
            }
            rescheduleAfterRun(result.budgetReached(), conf);
            return result;
        } finally {
            activeThread = null;
            executionLock.unlock();
            running.set(false);
        }
    }

    long getLastScheduledDelayMinutes() {
        return lastScheduledDelayMinutes;
    }

    private synchronized void rescheduleAfterRun(boolean budgetReached, JdbcConfiguration conf) {
        if (stopped || !scheduledEnabled || conf.getRetentionDays() <= 0) {
            return;
        }
        long nextDelayMinutes = budgetReached ? CATCHUP_COOLDOWN_MINUTES
                : TimeUnit.HOURS.toMinutes(conf.getRetentionIntervalHours());
        scheduleNext(nextDelayMinutes);
    }

    private synchronized void scheduleNext(long delayMinutes) {
        stopScheduledTask();
        lastScheduledDelayMinutes = delayMinutes;
        scheduledTask = scheduler.schedule(this::runScheduledOnce, delayMinutes, TimeUnit.MINUTES);
    }

    private void stopScheduledTask() {
        ScheduledFuture<?> task = scheduledTask;
        if (task != null) {
            task.cancel(true);
            scheduledTask = null;
        }
    }

    private PruneResult executePrune(@Nullable String targetItemName, int retentionDays, boolean keepLastValue,
            boolean dryRun, boolean scheduled) {
        long startNanos = System.nanoTime();
        Instant cutoff = Instant.now().minus(retentionDays, ChronoUnit.DAYS);
        if (cutoff.isBefore(MIN_VALID_CUTOFF)) {
            logger.warn("JDBC::retention: computed cutoff '{}' is before {}, aborting prune as clock sanity guard",
                    cutoff, MIN_VALID_CUTOFF);
            return new PruneResult(0, 0, 0, 0, false, dryRun, keepLastValue, Map.of());
        }

        JdbcConfiguration conf = configSupplier.get();
        JdbcBaseDAO dao = conf.getDBDAO();
        ZoneId timeZone = timeZoneSupplier.get();
        int batchSize = conf.getRetentionBatchSize();
        int maxRowsPerRun = scheduled ? conf.getRetentionMaxRowsPerRun() : 0;
        long maxDurationMs = scheduled && conf.getRetentionMaxDurationSeconds() > 0
                ? TimeUnit.SECONDS.toMillis(conf.getRetentionMaxDurationSeconds())
                : 0;
        int minPauseMs = conf.getRetentionBatchPauseMs();

        Map<String, String> snapshot = Map.copyOf(tableMapSupplier.get());
        List<Map.Entry<String, String>> entries;
        if (targetItemName != null) {
            String table = snapshot.get(targetItemName);
            if (table == null) {
                return new PruneResult(0, 0, 0, 0, false, dryRun, keepLastValue, Map.of());
            }
            entries = List.of(Map.entry(targetItemName, table));
        } else {
            entries = new ArrayList<>(snapshot.entrySet());
            entries.sort(Comparator.comparing(Map.Entry::getKey));
        }

        int totalTables = entries.size();
        if (totalTables == 0) {
            return new PruneResult(0, 0, 0, 0, false, dryRun, keepLastValue, Map.of());
        }

        int startIndex = (scheduled && targetItemName == null) ? Math.floorMod(nextTableIndex, totalTables) : 0;
        int tablesScanned = 0;
        int tablesPruned = 0;
        long totalRowsAffected = 0;
        boolean budgetReached = false;
        Map<String, Long> perTableCounts = new LinkedHashMap<>();

        for (int offset = 0; offset < totalTables; offset++) {
            if (stopped || (scheduled && !scheduledEnabled) || Thread.currentThread().isInterrupted()) {
                break;
            }
            if (isBudgetReached(totalRowsAffected, maxRowsPerRun, startNanos, maxDurationMs)) {
                budgetReached = true;
                if (scheduled && targetItemName == null) {
                    nextTableIndex = (startIndex + offset) % totalTables;
                }
                break;
            }

            int idx = (startIndex + offset) % totalTables;
            Map.Entry<String, String> entry = entries.get(idx);
            String itemName = entry.getKey();
            String table = entry.getValue();
            tablesScanned++;

            try {
                Optional<TableTimeRange> rangeOpt = dao.doGetTableTimeRange(table);
                if (rangeOpt.isEmpty()) {
                    continue;
                }
                TableTimeRange range = rangeOpt.get();
                if (!range.minInstant().isBefore(cutoff)) {
                    continue;
                }
                if (keepLastValue && range.minRaw().equals(range.maxRaw())) {
                    continue;
                }
                Object maxRawToKeep = keepLastValue ? range.maxRaw() : null;

                if (dryRun) {
                    long count = dao.doCountOldRows(table, cutoff, maxRawToKeep, timeZone);
                    if (count > 0) {
                        tablesPruned++;
                        totalRowsAffected += count;
                        perTableCounts.put(itemName, count);
                    }
                    continue;
                }

                long tableDeleted = 0;
                while (true) {
                    if (stopped || (scheduled && !scheduledEnabled) || Thread.currentThread().isInterrupted()) {
                        break;
                    }
                    if (isBudgetReached(totalRowsAffected, maxRowsPerRun, startNanos, maxDurationMs)) {
                        budgetReached = true;
                        if (scheduled && targetItemName == null) {
                            nextTableIndex = idx;
                        }
                        break;
                    }

                    int effectiveBatchSize = batchSize;
                    if (maxRowsPerRun > 0) {
                        long remainingRows = maxRowsPerRun - totalRowsAffected;
                        if (remainingRows <= 0) {
                            budgetReached = true;
                            if (scheduled && targetItemName == null) {
                                nextTableIndex = idx;
                            }
                            break;
                        }
                        effectiveBatchSize = (int) Math.min(batchSize, remainingRows);
                    }

                    long batchStartNanos = System.nanoTime();
                    int deleted = dao.doDeleteOldestBatch(table, cutoff, maxRawToKeep, effectiveBatchSize, timeZone);
                    long batchDurationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - batchStartNanos);

                    if (deleted <= 0) {
                        break;
                    }

                    tableDeleted += deleted;
                    totalRowsAffected += deleted;

                    if (deleted < effectiveBatchSize) {
                        break;
                    }

                    if (minPauseMs > 0) {
                        long pauseMs = Math.clamp(batchDurationMs, minPauseMs, MAX_ADAPTIVE_PAUSE_MS);
                        try {
                            Thread.sleep(pauseMs);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                }

                if (tableDeleted > 0) {
                    tablesPruned++;
                    perTableCounts.put(itemName, tableDeleted);
                }

                if (budgetReached) {
                    break;
                }
            } catch (JdbcSQLException e) {
                logger.warn("JDBC::retention: failed to prune table '{}' (item '{}'): {}", table, itemName,
                        e.getMessage());
            }
        }

        if (!budgetReached && scheduled && targetItemName == null) {
            nextTableIndex = 0;
        }

        long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
        return new PruneResult(tablesScanned, tablesPruned, totalRowsAffected, durationMs, budgetReached, dryRun,
                keepLastValue, Map.copyOf(perTableCounts));
    }

    private static boolean isBudgetReached(long totalRowsAffected, int maxRowsPerRun, long startNanos,
            long maxDurationMs) {
        if (maxRowsPerRun > 0 && totalRowsAffected >= maxRowsPerRun) {
            return true;
        }
        if (maxDurationMs > 0 && TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos) >= maxDurationMs) {
            return true;
        }
        return false;
    }
}
