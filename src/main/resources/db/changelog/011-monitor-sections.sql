--liquibase formatted sql

--changeset qcs:review-03-monitor-sections dbms:mysql runInTransaction:false
CREATE TABLE monitor_sections (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 environment_key VARCHAR(64) NOT NULL,
 client_scope VARCHAR(64) NOT NULL,
 name VARCHAR(100) NOT NULL,
 window_minutes INT NOT NULL,
 slack_destination VARCHAR(65) NULL,
 email_destination VARCHAR(254) NULL,
 revision BIGINT NOT NULL DEFAULT 0,
 UNIQUE(environment_key,client_scope,name),
 CHECK (slack_destination IS NOT NULL OR email_destination IS NOT NULL)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

--changeset qcs:review-04-monitor-targets dbms:mysql runInTransaction:false
CREATE TABLE monitor_targets (
 monitor_id BIGINT NOT NULL,
 binding_id BIGINT NOT NULL,
 client_scope VARCHAR(64) NOT NULL,
 PRIMARY KEY(monitor_id,binding_id),
 UNIQUE(binding_id,client_scope),
 FOREIGN KEY(monitor_id) REFERENCES monitor_sections(id),
 FOREIGN KEY(binding_id) REFERENCES application_connectors(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
