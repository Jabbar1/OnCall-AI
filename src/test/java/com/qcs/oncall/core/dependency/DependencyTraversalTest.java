package com.qcs.oncall.core.dependency;

import com.qcs.oncall.api.contract.dependency.DependencyGraph.*;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DependencyTraversalTest {
    @Test void boundsDepthRetainsProvenanceAndReportsAReadFailure() {
        var root = new Node(Type.APPLICATION, "root");
        var queue = new Node(Type.QUEUE, "queue");
        var database = new Node(Type.DATABASE, "database");
        var endpoint = new Node(Type.EXTERNAL_API, "endpoint");
        var hidden = new Node(Type.APPLICATION, "hidden");
        var graph = new DependencyTraversal((scope, node, direction, limit) -> {
            assertEquals("client-one", scope.client());
            assertEquals(Direction.DOWNSTREAM, direction);
            assertEquals(41, limit);
            if (node.equals(root)) return List.of(edge(root, queue), edge(root, hidden));
            if (node.equals(queue)) return List.of(edge(queue, root), edge(queue, database));
            if (node.equals(database)) return List.of(edge(database, endpoint));
            throw new AssertionError("Traversal exceeded its maximum depth");
        });
        var result = graph.traverse(new Scope("mock", "client-one"), root, Direction.DOWNSTREAM, node -> !node.equals(hidden));
        assertEquals(List.of(root, queue, database, endpoint), result.visits().stream().map(DependencyTraversal.Visit::node).toList());
        assertEquals(Provenance.INFERRED, result.visits().getLast().via().provenance());
        assertTrue(result.limited());
        assertFalse(result.unavailable());

        var partial = new DependencyTraversal((scope, node, direction, limit) -> {
            if (node.equals(root)) return List.of(edge(queue, root), edge(database, root));
            if (node.equals(queue)) throw new IllegalStateException("Synthetic read failure");
            return List.of();
        }).traverse(new Scope("mock", "client-one"), root, Direction.UPSTREAM, node -> true);
        assertEquals(3, partial.visits().size());
        assertTrue(partial.unavailable());
    }

    private static Edge edge(Node source, Node target) {
        return new Edge(source, target, Provenance.INFERRED, Instant.EPOCH);
    }
}
