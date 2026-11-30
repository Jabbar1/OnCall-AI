package com.qcs.oncall.core.dependency;

import com.qcs.oncall.api.contract.dependency.DependencyGraph;
import com.qcs.oncall.api.contract.dependency.DependencyGraph.*;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

public final class DependencyTraversal {
    private static final int MAX_DEPTH = 3;
    private static final int MAX_NODES = 20;
    private static final int MAX_NEIGHBORS = 40;
    private final DependencyGraph graph;

    public DependencyTraversal(DependencyGraph graph) {
        this.graph = graph;
    }

    public record Visit(Node node, int depth, Edge via) {}
    public record Result(List<Visit> visits, boolean limited, boolean unavailable) {
        public Result { visits = List.copyOf(visits); }
    }

    public Result traverse(Scope scope, Node root, Direction direction, Predicate<Node> allowed) {
        Objects.requireNonNull(scope);
        Objects.requireNonNull(root);
        Objects.requireNonNull(direction);
        if (!allowed.test(root)) return new Result(List.of(), false, false);
        var queue = new ArrayDeque<Visit>();
        var visited = new HashSet<Node>();
        var result = new ArrayList<Visit>();
        visited.add(root);
        queue.add(new Visit(root, 0, null));
        boolean limited = false;
        boolean unavailable = false;
        while (!queue.isEmpty()) {
            var current = queue.removeFirst();
            try {
                if (!allowed.test(current.node())) continue;
            } catch (RuntimeException failure) {
                unavailable = true;
                continue;
            }
            result.add(current);
            if (current.depth() == MAX_DEPTH) {
                limited = true;
                continue;
            }
            if (visited.size() >= MAX_NODES) {
                limited = true;
                continue;
            }
            List<Edge> edges;
            try {
                edges = graph.adjacent(scope, current.node(), direction, MAX_NEIGHBORS + 1);
            } catch (RuntimeException failure) {
                unavailable = true;
                continue;
            }
            if (edges.size() > MAX_NEIGHBORS) limited = true;
            for (var edge : edges.stream().limit(MAX_NEIGHBORS).toList()) {
                var origin = direction == Direction.DOWNSTREAM ? edge.source() : edge.target();
                if (!current.node().equals(origin)) continue;
                var neighbor = direction == Direction.DOWNSTREAM ? edge.target() : edge.source();
                if (visited.contains(neighbor)) continue;
                try {
                    if (!allowed.test(neighbor)) continue;
                } catch (RuntimeException failure) {
                    unavailable = true;
                    continue;
                }
                if (visited.size() >= MAX_NODES) {
                    limited = true;
                    break;
                }
                visited.add(neighbor);
                queue.addLast(new Visit(neighbor, current.depth() + 1, edge));
            }
        }
        return new Result(result, limited, unavailable);
    }
}
