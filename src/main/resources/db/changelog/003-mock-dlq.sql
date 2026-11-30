--liquibase formatted sql

--changeset qcs:m3-02-incidents dbms:mysql runInTransaction:false
CREATE TABLE dlq_incident_groups (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 fingerprint CHAR(64) NOT NULL,
 window_start DATETIME(6) NOT NULL,
 application_id BIGINT NOT NULL,
 client_scope VARCHAR(64) NOT NULL,
 occurrences BIGINT NOT NULL DEFAULT 1,
 UNIQUE(fingerprint,window_start),
 INDEX ix_dlq_incident_scope(application_id,client_scope,id),
 FOREIGN KEY (application_id) REFERENCES applications(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

--changeset qcs:m3-03-investigations dbms:mysql runInTransaction:false
CREATE TABLE dlq_investigations (
 event_id BIGINT NOT NULL PRIMARY KEY,
 client_scope VARCHAR(64) NOT NULL,
 status VARCHAR(16) NOT NULL CHECK(status IN ('COMPLETE','PARTIAL')),
 search_status VARCHAR(32) NOT NULL,
 evidence_json JSON NOT NULL,
 completed_at DATETIME(6) NOT NULL,
 FOREIGN KEY (event_id) REFERENCES operational_events(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
