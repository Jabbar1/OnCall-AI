package com.qcs.oncall.api.contract.dependency;

import java.time.Instant;
import java.util.List;

public interface DependencyGraph {
    enum Type { APPLICATION, QUEUE, DATABASE, EXTERNAL_API }
    enum Provenance { MANUAL, INFERRED, OBSERVED, OWNER_VERIFIED }
    enum Direction { UPSTREAM, DOWNSTREAM }

    record Scope(String environment, String client) {
        public Scope {
            if (environment == null || !environment.matches("[a-z][a-z0-9_-]{0,63}")
                    || client == null || !client.matches("[a-z][a-z0-9_-]{0,63}")) {
                throw new IllegalArgumentException("Invalid dependency scope");
            }
        }
    }

    record Node(Type type, String key) {
        public Node {
            if (type == null || key == null || !key.matches("[a-z][a-z0-9_-]{0,127}")) {
                throw new IllegalArgumentException("Invalid dependency node");
            }
        }
    }

    record Edge(Node source, Node target, Provenance provenance, Instant recordedAt) {}

    List<Edge> adjacent(Scope scope, Node node, Direction direction, int limit);
}
