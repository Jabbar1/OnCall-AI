--liquibase formatted sql

--changeset qcs:m3-01-slack-routes dbms:mysql runInTransaction:false
CREATE TABLE slack_alert_routes (
 workspace_id VARCHAR(32) NOT NULL,
 channel_id VARCHAR(32) NOT NULL,
 bot_id VARCHAR(32) NOT NULL,
 queue_key VARCHAR(80) NOT NULL,
 application_id BIGINT NOT NULL,
 client_scope VARCHAR(64) NOT NULL,
 enabled BOOLEAN NOT NULL DEFAULT FALSE CHECK (enabled IN (0,1)),
 PRIMARY KEY (workspace_id,channel_id,bot_id,queue_key),
 FOREIGN KEY (application_id) REFERENCES applications(id),
 CHECK (REGEXP_LIKE(client_scope,'^[a-z][a-z0-9_-]{0,63}$','c'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
