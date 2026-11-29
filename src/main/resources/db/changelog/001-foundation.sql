--liquibase formatted sql

-- Forward-only MySQL DDL; each table is a separate changeset because DDL implicitly commits.

--changeset qcs:m1-01-environments dbms:mysql runInTransaction:false
CREATE TABLE environments (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, environment_key VARCHAR(64) NOT NULL UNIQUE, enabled BOOLEAN NOT NULL DEFAULT FALSE CHECK (enabled IN (0,1)), revision BIGINT NOT NULL DEFAULT 0 CHECK (revision >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

--changeset qcs:m1-02-application_profiles dbms:mysql runInTransaction:false
CREATE TABLE application_profiles (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, profile_key VARCHAR(64) NOT NULL UNIQUE, defaults_json JSON NOT NULL, revision BIGINT NOT NULL DEFAULT 0 CHECK (revision >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

--changeset qcs:m1-03-applications dbms:mysql runInTransaction:false
CREATE TABLE applications (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, service_key VARCHAR(128) NOT NULL, environment_id BIGINT NOT NULL,
 profile_id BIGINT NULL, owner_team VARCHAR(128) NOT NULL, enabled BOOLEAN NOT NULL DEFAULT FALSE CHECK (enabled IN (0,1)),
 mode VARCHAR(16) NOT NULL DEFAULT 'MOCK' CHECK (mode IN ('MOCK','SHADOW','ACTIVE','MANUAL')), revision BIGINT NOT NULL DEFAULT 0 CHECK (revision >= 0),
 UNIQUE(service_key,environment_id), FOREIGN KEY(environment_id) REFERENCES environments(id),
 FOREIGN KEY(profile_id) REFERENCES application_profiles(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

--changeset qcs:m1-04-connector_types dbms:mysql runInTransaction:false
CREATE TABLE connector_types (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, type_key VARCHAR(64) NOT NULL UNIQUE, schema_version INT NOT NULL CHECK(schema_version > 0), operations_json JSON NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

--changeset qcs:m1-05-connector_instances dbms:mysql runInTransaction:false
CREATE TABLE connector_instances (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, type_id BIGINT NOT NULL, instance_key VARCHAR(128) NOT NULL UNIQUE,
 endpoint_ref VARCHAR(255) NOT NULL, secret_ref VARCHAR(255) NULL, enabled BOOLEAN NOT NULL DEFAULT FALSE CHECK (enabled IN (0,1)), config_json JSON NOT NULL, revision BIGINT NOT NULL DEFAULT 0 CHECK (revision >= 0),
 FOREIGN KEY(type_id) REFERENCES connector_types(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

--changeset qcs:m1-06-application_connectors dbms:mysql runInTransaction:false
CREATE TABLE application_connectors (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, application_id BIGINT NOT NULL, instance_id BIGINT NOT NULL,
 binding_key VARCHAR(128) NOT NULL, enabled BOOLEAN NOT NULL DEFAULT FALSE CHECK (enabled IN (0,1)), mapping_json JSON NOT NULL, revision BIGINT NOT NULL DEFAULT 0 CHECK (revision >= 0),
 UNIQUE(application_id,binding_key), FOREIGN KEY(application_id) REFERENCES applications(id),
 FOREIGN KEY(instance_id) REFERENCES connector_instances(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

--changeset qcs:m1-07-feature_definitions dbms:mysql runInTransaction:false
CREATE TABLE feature_definitions (
 feature_key VARCHAR(128) NOT NULL PRIMARY KEY, default_enabled BOOLEAN NOT NULL DEFAULT FALSE CHECK(default_enabled IN (0,1)),
 schema_version INT NOT NULL CHECK(schema_version > 0), description VARCHAR(512) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

--changeset qcs:m1-08-feature_overrides dbms:mysql runInTransaction:false
CREATE TABLE feature_overrides (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, scope_type VARCHAR(16) NOT NULL CHECK(scope_type IN ('GLOBAL','ENVIRONMENT','PROFILE','APPLICATION','CLIENT')),
 scope_key VARCHAR(191) NOT NULL, feature_key VARCHAR(128) NOT NULL, enabled BOOLEAN NOT NULL DEFAULT FALSE CHECK (enabled IN (0,1)), config_json JSON NOT NULL, revision BIGINT NOT NULL DEFAULT 0 CHECK (revision >= 0),
 CHECK(length(scope_key) > 0 AND (scope_type <> 'GLOBAL' OR scope_key = '*')),
 UNIQUE(scope_type,scope_key,feature_key), FOREIGN KEY(feature_key) REFERENCES feature_definitions(feature_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

--changeset qcs:m1-09-global_settings dbms:mysql runInTransaction:false
CREATE TABLE global_settings (
 setting_key VARCHAR(128) NOT NULL PRIMARY KEY, value_json JSON NOT NULL, revision BIGINT NOT NULL DEFAULT 0 CHECK (revision >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

--changeset qcs:m1-10-configuration_audit dbms:mysql runInTransaction:false
CREATE TABLE configuration_audit (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, actor_id VARCHAR(128) NOT NULL, resource_type VARCHAR(64) NOT NULL,
 resource_key VARCHAR(191) NOT NULL, action VARCHAR(64) NOT NULL, safe_before_json JSON NULL,
 safe_after_json JSON NOT NULL, occurred_at DATETIME(6) NOT NULL, INDEX ix_audit_resource(resource_type,resource_key,occurred_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

--changeset qcs:m1-11-operational_events dbms:mysql runInTransaction:false
CREATE TABLE operational_events (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, source_instance VARCHAR(128) NOT NULL, external_id VARCHAR(191) NOT NULL,
 app_id BIGINT NULL, event_type VARCHAR(128) NOT NULL, occurred_at DATETIME(6) NOT NULL, received_at DATETIME(6) NOT NULL,
 status VARCHAR(16) NOT NULL DEFAULT 'RECEIVED' CHECK(status IN ('RECEIVED','PROCESSING','PROCESSED','RETRY','DEAD_LETTER')),
 sanitized_payload_json JSON NOT NULL, attempts INT NOT NULL DEFAULT 0 CHECK(attempts >= 0), lease_until DATETIME(6) NULL,
 UNIQUE(source_instance,external_id), FOREIGN KEY(app_id) REFERENCES applications(id),
 INDEX ix_event_status_lease(status,lease_until), INDEX ix_event_app_time(app_id,occurred_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

--changeset qcs:m1-12-outbox dbms:mysql runInTransaction:false
CREATE TABLE outbox (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, idempotency_key VARCHAR(191) NOT NULL UNIQUE, type VARCHAR(64) NOT NULL,
 sanitized_payload_json JSON NOT NULL, state VARCHAR(16) NOT NULL DEFAULT 'PENDING' CHECK(state IN ('PENDING','PROCESSING','SENT','RETRY','DEAD_LETTER')),
 attempts INT NOT NULL DEFAULT 0 CHECK(attempts >= 0), next_attempt_at DATETIME(6) NOT NULL,
 lease_until DATETIME(6) NULL, created_at DATETIME(6) NOT NULL,
 INDEX ix_outbox_due(state,next_attempt_at), INDEX ix_outbox_lease(state,lease_until)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
