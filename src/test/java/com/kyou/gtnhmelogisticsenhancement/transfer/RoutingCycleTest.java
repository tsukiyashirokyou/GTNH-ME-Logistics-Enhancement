package com.kyou.gtnhmelogisticsenhancement.transfer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.Test;

public class RoutingCycleTest {

    private final TargetRegistry registry = new TargetRegistry();
    private final AtomicReference<Object> source = new AtomicReference<>(new Object());
    private final Map<UUID, AtomicReference<Object>> grids = new HashMap<>();
    private final AtomicInteger lookups = new AtomicInteger();

    @Test
    public void destinationGuardChecksOnlyTheUsedGridAndStillReadsCurrentPermission() {
        for (int i = 0; i < TargetRegistry.MAX_TARGETS; i++) {
            this.add(new Object(), 0);
        }
        this.registry.setRoute(0, TargetRegistry.Route.automatic());
        final AtomicInteger identityChecks = new AtomicInteger();
        final AtomicBoolean permitted = new AtomicBoolean(true);
        final RoutingCycle<Object> cycle = new RoutingCycle<>(this.registry, this.source::get, binding -> {
            final AtomicReference<Object> current = this.grids.get(binding.getId());
            return new RoutingCycle.Endpoint<>(current.get(), () -> {
                identityChecks.incrementAndGet();
                return current.get();
            }, permitted::get);
        });
        cycle.prepare(TargetRegistry.MAX_TARGETS);
        final RoutingCycle.Target<Object> target = cycle.targetsForGroup(0)
            .get(0);
        identityChecks.set(0);
        assertTrue(cycle.canUse(target));
        assertEquals(1, identityChecks.get());
        permitted.set(false);
        assertFalse(cycle.canUse(target));
        permitted.set(true);
        final RoutingCycle.Target<Object> other = cycle.targetsForGroup(0)
            .get(1);
        final AtomicReference<Object> selectedGrid = this.grids.get(
            target.getBinding()
                .getId());
        final AtomicReference<Object> otherGrid = this.grids.get(
            other.getBinding()
                .getId());
        otherGrid.set(target.getGrid());
        assertTrue(cycle.canUse(target));
        assertFalse(cycle.isTopologyValid());
        selectedGrid.set(other.getGrid());
        assertFalse(cycle.canUse(target));
        selectedGrid.set(target.getGrid());
        this.source.set(target.getGrid());
        assertFalse(cycle.canUse(target));
    }

    @Test
    public void duplicateInterfacesCreateOneRuntimeDestinationWithoutErasingBindings() {
        final Object grid = new Object();
        final TransferTarget high = this.add(grid, 20);
        final TransferTarget low = this.add(grid, 0);
        this.registry.setRoute(0, TargetRegistry.Route.automatic());
        final RoutingCycle<Object> cycle = this.prepared();
        assertEquals(
            1,
            cycle.targetsForGroup(0)
                .size());
        assertEquals(
            high.getId(),
            cycle.targetsForGroup(0)
                .get(0)
                .getBinding()
                .getId());
        assertEquals(RoutingCycle.Status.DUPLICATE_GRID, cycle.getStatus(low.getId()));
        assertEquals(
            2,
            this.registry.getTargets()
                .size());
    }

    @Test
    public void splitRebuildsTwoDestinationsFromTheOriginalBindingsNextCycle() {
        final Object joined = new Object();
        this.add(joined, 10);
        final TransferTarget other = this.add(joined, 0);
        this.registry.setRoute(0, TargetRegistry.Route.automatic());
        final RoutingCycle<Object> previous = this.prepared();
        this.grids.get(other.getId())
            .set(new Object());
        assertFalse(previous.isTopologyValid());
        assertEquals(
            2,
            this.prepared()
                .targetsForGroup(0)
                .size());
        assertEquals(
            2,
            this.registry.getTargets()
                .size());
    }

    @Test
    public void mergeInvalidatesTheOldCycleEvenWhenTheNextDestinationRetainsItsGridObject() {
        final Object survivor = new Object();
        final TransferTarget first = this.add(new Object(), 10);
        this.add(survivor, 0);
        this.registry.setRoute(0, TargetRegistry.Route.automatic());
        final RoutingCycle<Object> previous = this.prepared();
        this.grids.get(first.getId())
            .set(survivor);
        assertFalse(previous.isTopologyValid());
        assertEquals(
            1,
            this.prepared()
                .targetsForGroup(0)
                .size());
        assertEquals(
            2,
            this.registry.getTargets()
                .size());
    }

    @Test
    public void equalityAndHashCodesCannotCollapseDifferentGridObjects() {
        this.add(new EqualGrid(), 0);
        this.add(new EqualGrid(), 0);
        this.registry.setRoute(0, TargetRegistry.Route.automatic());
        assertEquals(
            2,
            this.prepared()
                .targetsForGroup(0)
                .size());
    }

    @Test
    public void sourceGridIsRejectedByIdentity() {
        final TransferTarget self = this.add(this.source.get(), 0);
        this.registry.setRoute(0, TargetRegistry.Route.automatic());
        final RoutingCycle<Object> cycle = this.prepared();
        assertTrue(
            cycle.targetsForGroup(0)
                .isEmpty());
        assertEquals(RoutingCycle.Status.OFFLINE_OR_FORBIDDEN, cycle.getStatus(self.getId()));
    }

    @Test
    public void unassignedAutomaticAndSpecifiedGroupsAreIndependent() {
        final TransferTarget first = this.add(new Object(), 10);
        final TransferTarget second = this.add(new Object(), 0);
        this.registry.setRoute(0, TargetRegistry.Route.automatic());
        this.registry.setRoute(1, TargetRegistry.Route.specific(second.getId()));
        final RoutingCycle<Object> cycle = this.prepared();
        assertEquals(
            2,
            cycle.targetsForGroup(0)
                .size());
        assertEquals(
            second.getId(),
            cycle.targetsForGroup(1)
                .get(0)
                .getBinding()
                .getId());
        assertTrue(
            cycle.targetsForGroup(2)
                .isEmpty());
        assertEquals(
            first.getId(),
            cycle.targetsForGroup(0)
                .get(0)
                .getBinding()
                .getId());
    }

    @Test
    public void specifiedDuplicateStillResolvesItsOwnBindingWithoutFallback() {
        final Object same = new Object();
        this.add(same, 10);
        final TransferTarget selected = this.add(same, 0);
        this.registry.setRoute(0, TargetRegistry.Route.specific(selected.getId()));
        assertEquals(
            selected.getId(),
            this.prepared()
                .targetsForGroup(0)
                .get(0)
                .getBinding()
                .getId());
    }

    @Test
    public void offlineBindingIsSkippedWithoutDestroyingItsConfiguration() {
        final TransferTarget offline = this.add(null, 10);
        final TransferTarget online = this.add(new Object(), 0);
        this.registry.setRoute(0, TargetRegistry.Route.automatic());
        this.registry.setRoute(1, TargetRegistry.Route.specific(offline.getId()));
        final RoutingCycle<Object> cycle = this.prepared();
        assertEquals(
            1,
            cycle.targetsForGroup(0)
                .size());
        assertEquals(
            online.getId(),
            cycle.targetsForGroup(0)
                .get(0)
                .getBinding()
                .getId());
        assertTrue(
            cycle.targetsForGroup(1)
                .isEmpty());
        assertEquals(
            2,
            this.registry.getTargets()
                .size());
    }

    @Test
    public void resolutionHonorsThePerTickBudgetAndDoesNotResolveAgainPerType() {
        for (int index = 0; index < 9; index++) {
            this.add(new Object(), 0);
        }
        final RoutingCycle<Object> cycle = this.cycle();
        assertFalse(cycle.prepare(4));
        assertEquals(4, this.lookups.get());
        assertFalse(cycle.prepare(4));
        assertTrue(cycle.prepare(4));
        assertEquals(9, this.lookups.get());
        cycle.prepare(4);
        cycle.targetsForGroup(0);
        cycle.targetsForGroup(1);
        assertEquals(9, this.lookups.get());
    }

    @Test
    public void laterGroupsResolveOnlyNewBindingsAndKeepTheOriginalGroupCursor() {
        final Object sharedGrid = new Object();
        final TransferTarget low = this.add(sharedGrid, 0);
        final TransferTarget unassigned = this.add(new Object(), 100);
        final TransferTarget high = this.add(sharedGrid, 20);
        final TransferTarget backup = this.add(new Object(), 10);
        this.registry.setRoute(0, TargetRegistry.Route.specific(low.getId()));
        this.registry.setRoute(1, TargetRegistry.Route.specific(Arrays.asList(low.getId(), backup.getId(), high.getId())));
        this.registry.setRoute(2, TargetRegistry.Route.specific(unassigned.getId()));
        final RoutingCycle<Object> cycle = this.cycle(1);

        assertTrue(cycle.prepare(1));
        assertEquals(1, this.lookups.get());
        assertEquals(RoutingCycle.Status.READY, cycle.getStatus(low.getId()));
        assertEquals(RoutingCycle.Status.UNVALIDATED, cycle.getStatus(unassigned.getId()));
        final List<RoutingCycle.Target<Object>> original = cycle.targetsForGroup(0);
        assertSame(low, original.get(0).getBinding());

        cycle.ensureGroups(3);
        assertFalse(cycle.prepare(1));
        cycle.ensureGroups(3);
        assertTrue(cycle.prepare(1));
        assertEquals(3, this.lookups.get());
        assertSame(original, cycle.targetsForGroup(0));
        final List<RoutingCycle.Target<Object>> added = cycle.targetsForGroup(1);
        assertSame(high, added.get(0).getBinding());
        assertSame(backup, added.get(1).getBinding());
        assertEquals(2, added.size());
        assertEquals(RoutingCycle.Status.READY, cycle.getStatus(high.getId()));
        assertEquals(RoutingCycle.Status.DUPLICATE_GRID, cycle.getStatus(low.getId()));
        assertEquals(RoutingCycle.Status.UNVALIDATED, cycle.getStatus(unassigned.getId()));
        assertTrue(cycle.targetsForGroup(2).isEmpty());
    }

    @Test
    public void prioritiesAndGroupSelectionsAreSnapshotsForTheCycle() {
        final TransferTarget first = this.add(new Object(), 10);
        final TransferTarget second = this.add(new Object(), 0);
        this.registry.setRoute(0, TargetRegistry.Route.automatic());
        final RoutingCycle<Object> previous = this.prepared();
        this.registry.updateMetadata(second.getId(), "Now preferred", 20);
        assertSame(
            first,
            previous.targetsForGroup(0)
                .get(0)
                .getBinding());
        assertEquals(
            second.getId(),
            this.prepared()
                .targetsForGroup(0)
                .get(0)
                .getBinding()
                .getId());
        this.registry.setRoute(0, TargetRegistry.Route.unassigned());
        assertEquals(
            2,
            previous.targetsForGroup(0)
                .size());
    }

    @Test
    public void changingTheSourceGridInvalidatesTheCycle() {
        this.add(new Object(), 0);
        final RoutingCycle<Object> cycle = this.prepared();
        this.source.set(new Object());
        assertFalse(cycle.isTopologyValid());
    }

    @Test
    public void specifiedSubsetUsesDevicePriorityAndStableRegistrationOrderRatherThanSelectionOrder() {
        final TransferTarget first = this.add(new Object(), 10);
        final TransferTarget second = this.add(new Object(), 10);
        this.add(new Object(), 100);
        final TransferTarget high = this.add(new Object(), 20);
        this.registry.setRoute(
            0,
            TargetRegistry.Route.specific(java.util.Arrays.asList(second.getId(), high.getId(), first.getId())));
        final java.util.List<RoutingCycle.Target<Object>> targets = this.prepared()
            .targetsForGroup(0);
        assertEquals(3, targets.size());
        assertEquals(
            high.getId(),
            targets.get(0)
                .getBinding()
                .getId());
        assertEquals(
            first.getId(),
            targets.get(1)
                .getBinding()
                .getId());
        assertEquals(
            second.getId(),
            targets.get(2)
                .getBinding()
                .getId());
    }

    @Test
    public void multiSelectionReevaluatesMergedAndSplitGridsWithoutErasingBindings() {
        final Object merged = new Object();
        final TransferTarget first = this.add(merged, 10);
        final TransferTarget second = this.add(merged, 0);
        this.registry
            .setRoute(0, TargetRegistry.Route.specific(java.util.Arrays.asList(first.getId(), second.getId())));
        final RoutingCycle<Object> before = this.prepared();
        assertEquals(
            1,
            before.targetsForGroup(0)
                .size());
        this.grids.get(second.getId())
            .set(new Object());
        assertFalse(before.isTopologyValid());
        assertEquals(
            2,
            this.prepared()
                .targetsForGroup(0)
                .size());
        assertEquals(
            2,
            this.registry.getRoute(0)
                .getTargetIds()
                .size());
        this.registry.setRoute(7, TargetRegistry.Route.specific(java.util.Collections.emptySet()));
        assertTrue(
            this.prepared()
                .targetsForGroup(7)
                .isEmpty());
    }

    private TransferTarget add(final Object grid, final int priority) {
        final TransferTarget binding = new TransferTarget(
            UUID.randomUUID(),
            0,
            this.grids.size(),
            64,
            0,
            "Interface",
            priority);
        this.registry.register(binding);
        this.grids.put(binding.getId(), new AtomicReference<>(grid));
        return binding;
    }

    private RoutingCycle<Object> cycle() {
        return new RoutingCycle<>(this.registry, this.source::get, this::resolve);
    }

    private RoutingCycle<Object> cycle(final int groups) {
        return new RoutingCycle<>(this.registry, this.source::get, this::resolve, groups);
    }

    private RoutingCycle.Endpoint<Object> resolve(final TransferTarget binding) {
        this.lookups.incrementAndGet();
        final AtomicReference<Object> reference = this.grids.get(binding.getId());
        return reference.get() == null ? null : new RoutingCycle.Endpoint<>(reference.get(), reference::get, () -> true);
    }

    private RoutingCycle<Object> prepared() {
        final RoutingCycle<Object> cycle = this.cycle();
        while (!cycle.prepare(4)) {
            // Ordinary JVM model only; production calls prepare once per tick.
        }
        return cycle;
    }

    private static final class EqualGrid {

        @Override
        public boolean equals(final Object other) {
            return other instanceof EqualGrid;
        }

        @Override
        public int hashCode() {
            return 1;
        }
    }
}
