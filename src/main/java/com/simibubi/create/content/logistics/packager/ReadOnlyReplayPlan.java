package com.simibubi.create.content.logistics.packager;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Pure allocation across exact, verified physical pool views. Unknown paths require the existing fallback. */
final class ReadOnlyReplayPlan<T> {
    enum Result { FEASIBLE, INFEASIBLE, UNKNOWN }

    record View<T>(T resource, Object pool, long units, long rate, long keepItems, boolean allowed) {
        static <T> View<T> unknown(T resource) {
            return new View<>(resource, null, 0, 0, 0, false);
        }
    }
    record Request<T>(T resource, long amount, List<View<T>> orderedViews) {}

    static <T> Result validate(List<Request<T>> requests) {
        Map<Object, Long> initial = new HashMap<>();
        Map<Object, Long> remainingUnits = new HashMap<>();
        // Reject inconsistent physical snapshots before modeling any request.
        for (Request<T> request : requests) {
            if (request.resource() == null || request.amount() <= 0)
                return Result.INFEASIBLE;
            for (View<T> view : request.orderedViews()) {
                if (view.pool() == null)
                    continue;
                if (view.units() < 0 || view.rate() <= 0 || view.keepItems() < 0)
                    return Result.UNKNOWN;
                Long previous = initial.putIfAbsent(view.pool(), view.units());
                if (previous != null && previous.longValue() != view.units())
                    return Result.UNKNOWN;
            }
        }
        for (Request<T> request : requests) {
            long remaining = request.amount();
            for (View<T> view : request.orderedViews()) {
                if (remaining == 0)
                    break;
                if (view.resource() == null)
                    return Result.UNKNOWN;
                if (!Objects.equals(request.resource(), view.resource()))
                    continue;
                // An unrecognized matching leaf can alter greedy dispatch routing.
                if (view.pool() == null)
                    return Result.UNKNOWN;
                if (!view.allowed())
                    continue;
                long units = remainingUnits.getOrDefault(view.pool(), view.units());
                long available = Math.max(0, units / view.rate() - view.keepItems());
                long take = Math.min(remaining, available);
                remainingUnits.put(view.pool(), units - take * view.rate());
                remaining -= take;
            }
            if (remaining != 0)
                return Result.INFEASIBLE;
        }
        return Result.FEASIBLE;
    }
}
