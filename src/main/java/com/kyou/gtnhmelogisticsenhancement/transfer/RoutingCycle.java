package com.kyou.gtnhmelogisticsenhancement.transfer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

import com.kyou.gtnhmelogisticsenhancement.tile.DriveSlotLayout;

/** A bounded, disposable view of the current topology, separate from persistent interface bindings. */
public final class RoutingCycle<G> {

    private static final int ALL_GROUPS = (1 << DriveSlotLayout.GROUP_COUNT) - 1;

    public enum Status {
        UNVALIDATED,
        OFFLINE_OR_FORBIDDEN,
        READY,
        DUPLICATE_GRID
    }

    public static final class Endpoint<G> {

        private final G grid;
        private final Supplier<G> currentGrid;
        private final BooleanSupplier available;

        public Endpoint(final G grid, final Supplier<G> currentGrid, final BooleanSupplier available) {
            this.grid = Objects.requireNonNull(grid, "grid");
            this.currentGrid = currentGrid;
            this.available = available;
        }

        public G getGrid() {
            return this.grid;
        }

        public boolean isAvailable() {
            return this.isOnOriginalGrid() && this.available.getAsBoolean();
        }

        boolean isOnOriginalGrid() {
            return this.currentGrid.get() == this.grid;
        }
    }

    public static final class Target<G> {

        private final TransferTarget binding;
        private final Endpoint<G> endpoint;

        private Target(final TransferTarget binding, final Endpoint<G> endpoint) {
            this.binding = binding;
            this.endpoint = endpoint;
        }

        public TransferTarget getBinding() {
            return this.binding;
        }

        public G getGrid() {
            return this.endpoint.getGrid();
        }

        boolean isOnOriginalGrid() {
            return this.endpoint.isOnOriginalGrid();
        }

        public boolean isAvailable() {
            return this.endpoint.isAvailable();
        }
    }

    private final TargetRegistry registry;
    private final List<TransferTarget> orderedBindings;
    private final List<TransferTarget> pendingBindings = new ArrayList<>();
    private final Set<UUID> scheduledBindings = new HashSet<>();
    private final TargetRegistry.Route[] routes = new TargetRegistry.Route[DriveSlotLayout.GROUP_COUNT];
    private final Map<UUID, Target<G>> resolved = new HashMap<>();
    private final Map<UUID, Status> statuses = new HashMap<>();
    private final Map<Integer, List<Target<G>>> groupTargets = new HashMap<>();
    private final Map<G, TransferTarget> firstByGrid = new IdentityHashMap<>();
    private final Supplier<G> sourceGrid;
    private final G originalSourceGrid;
    private final Function<TransferTarget, Endpoint<G>> lookup;
    private int scheduledGroups;
    private int next;

    public RoutingCycle(final TargetRegistry registry, final Supplier<G> sourceGrid,
        final Function<TransferTarget, Endpoint<G>> lookup) {
        this(registry, sourceGrid, lookup, 0);
        this.scheduledGroups = ALL_GROUPS;
        this.pendingBindings.addAll(this.orderedBindings);
    }

    public RoutingCycle(final TargetRegistry registry, final Supplier<G> sourceGrid,
        final Function<TransferTarget, Endpoint<G>> lookup, final int groups) {
        this.registry = registry;
        this.orderedBindings = registry.byPriority();
        for (int group = 0; group < this.routes.length; group++) {
            this.routes[group] = registry.getRoute(group);
        }
        this.sourceGrid = sourceGrid;
        this.originalSourceGrid = sourceGrid.get();
        this.lookup = lookup;
        this.ensureGroups(groups);
    }

    /** Adds only bindings relevant to newly due groups. An existing group keeps its prepared target order. */
    public void ensureGroups(final int groups) {
        final int added = groups & ~this.scheduledGroups;
        if (added == 0) {
            return;
        }
        for (final TransferTarget binding : this.registry.byPriority(added)) {
            if (this.scheduledBindings.add(binding.getId())) {
                this.pendingBindings.add(binding);
            }
        }
        this.scheduledGroups |= added;
    }

    /** Performs at most budget world/interface lookups; idle devices never call this. */
    public boolean prepare(final int budget) {
        if (budget <= 0) {
            throw new IllegalArgumentException("Resolution budget must be positive");
        }
        for (int checked = 0; checked < budget && this.next < this.pendingBindings.size(); checked++) {
            final TransferTarget binding = this.pendingBindings.get(this.next++);
            final Endpoint<G> endpoint = this.lookup.apply(binding);
            if (endpoint == null || !endpoint.isAvailable() || endpoint.getGrid() == this.originalSourceGrid) {
                this.statuses.put(binding.getId(), Status.OFFLINE_OR_FORBIDDEN);
            } else {
                this.resolved.put(binding.getId(), new Target<>(binding, endpoint));
                final TransferTarget first = this.firstByGrid.get(endpoint.getGrid());
                if (first == null || this.orderedBindings.indexOf(binding) < this.orderedBindings.indexOf(first)) {
                    this.firstByGrid.put(endpoint.getGrid(), binding);
                    this.statuses.put(binding.getId(), Status.READY);
                    if (first != null) {
                        this.statuses.put(first.getId(), Status.DUPLICATE_GRID);
                    }
                } else {
                    this.statuses.put(binding.getId(), Status.DUPLICATE_GRID);
                }
            }
        }
        return this.isPrepared();
    }

    public boolean isPrepared() {
        return this.next == this.pendingBindings.size();
    }

    public boolean isSourceValid() {
        return this.originalSourceGrid != null && this.sourceGrid.get() == this.originalSourceGrid;
    }

    /** Full snapshot validation for diagnostics. Active writes validate only their source and destination. */
    public boolean isTopologyValid() {
        if (!this.isSourceValid()) {
            return false;
        }
        for (final Target<G> target : this.resolved.values()) {
            if (!target.isOnOriginalGrid()) {
                return false;
            }
        }
        return true;
    }

    boolean canUse(final Target<G> target) {
        final UUID id = target.getBinding()
            .getId();
        return this.resolved.get(id) == target && this.isSourceValid() && target.isAvailable();
    }

    public List<Target<G>> targetsForGroup(final int group) {
        DriveSlotLayout.slot(group, 0);
        if (!this.isPrepared()) {
            throw new IllegalStateException("Resolve the cycle before routing");
        }
        if (this.groupTargets.containsKey(group)) {
            return this.groupTargets.get(group);
        }
        final TargetRegistry.Route route = this.routes[group];
        final List<Target<G>> result = new ArrayList<>();
        final Map<G, Boolean> grids = new IdentityHashMap<>();
        if ((this.scheduledGroups & 1 << group) == 0) return Collections.emptyList();
        for (final TransferTarget binding : this.orderedBindings) {
            if (route.getMode() == TargetRegistry.Mode.UNASSIGNED
                || route.getMode() == TargetRegistry.Mode.SPECIFIC && !route.getTargetIds()
                    .contains(binding.getId())) {
                continue;
            }
            final Target<G> target = this.resolved.get(binding.getId());
            if (target != null && grids.put(target.getGrid(), Boolean.TRUE) == null) {
                result.add(target);
            }
        }
        final List<Target<G>> snapshot = Collections.unmodifiableList(result);
        this.groupTargets.put(group, snapshot);
        return snapshot;
    }

    public Status getStatus(final UUID id) {
        return this.statuses.getOrDefault(id, Status.UNVALIDATED);
    }

    Map<UUID, Status> getStatuses() {
        return Collections.unmodifiableMap(this.statuses);
    }

    boolean hasResolvedTargets() {
        return !this.resolved.isEmpty();
    }

    public G getResolvedGrid(final UUID id) {
        final Target<G> target = this.resolved.get(id);
        return target == null ? null : target.getGrid();
    }
}
