--liquibase formatted sql

--changeset qcs:m7-01-incident-operations dbms:mysql runInTransaction:false
CREATE TABLE incident_operations (
 incident_id BIGINT NOT NULL PRIMARY KEY,
 lifecycle VARCHAR(16) NOT NULL CHECK(lifecycle IN ('OPEN','ACKNOWLEDGED','RESOLVED')),
 revision BIGINT NOT NULL CHECK(revision>=1),
 acknowledged_by VARCHAR(128) NULL,
 acknowledged_at DATETIME(6) NULL,
 escalated_at DATETIME(6) NULL,
 verified_by VARCHAR(128) NULL,
 verified_event_id BIGINT NULL,
 resolution_code VARCHAR(32) NULL,
 resolved_at DATETIME(6) NULL,
 FOREIGN KEY (incident_id) REFERENCES dlq_incident_groups(id),
 FOREIGN KEY (verified_event_id) REFERENCES dlq_investigations(event_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

--changeset qcs:m7-02-report-schedules dbms:mysql runInTransaction:false
CREATE TABLE operations_report_schedules (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 application_id BIGINT NOT NULL,
 client_scope VARCHAR(64) NOT NULL,
 zone_id VARCHAR(64) NOT NULL,
 worker_actor VARCHAR(128) NOT NULL,
 reply_binding VARCHAR(128) NULL,
 thread_scope VARCHAR(65) NULL,
 enabled BOOLEAN NOT NULL CHECK(enabled IN (0,1)),
 revision BIGINT NOT NULL CHECK(revision>=0),
 next_due_at DATETIME(6) NOT NULL,
 UNIQUE(application_id,client_scope),
 INDEX ix_mock_report_due (enabled,next_due_at,id),
 FOREIGN KEY(application_id) REFERENCES applications(id),
 CHECK ((reply_binding IS NULL AND thread_scope IS NULL) OR (reply_binding IS NOT NULL AND thread_scope IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

--changeset qcs:m7-03-report-results dbms:mysql runInTransaction:false
CREATE TABLE operations_reports (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 schedule_id BIGINT NOT NULL,
 window_start DATETIME(6) NOT NULL,
 window_end DATETIME(6) NOT NULL,
 created_at DATETIME(6) NOT NULL,
 report_json JSON NOT NULL,
 UNIQUE(schedule_id,window_start,window_end),
 FOREIGN KEY (schedule_id) REFERENCES operations_report_schedules(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
