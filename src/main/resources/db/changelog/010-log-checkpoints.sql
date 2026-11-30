--liquibase formatted sql

--changeset qcs:review-01-log-window-width dbms:mysql runInTransaction:false
ALTER TABLE proactive_log_windows
 ADD COLUMN window_seconds INT NOT NULL DEFAULT 300,
 ADD INDEX ix_log_window_application (application_id),
 DROP PRIMARY KEY,
 ADD PRIMARY KEY (application_id,binding_id,client_scope,window_seconds,window_start);

--changeset qcs:review-02-log-checkpoints dbms:mysql runInTransaction:false
CREATE TABLE log_checkpoints (
 application_id BIGINT NOT NULL,
 binding_id BIGINT NOT NULL,
 client_scope VARCHAR(64) NOT NULL,
 window_minutes INT NOT NULL DEFAULT 5 CHECK(window_minutes IN (1,2,3,4,5,6,10,12,15)),
 late_delay_seconds INT NOT NULL DEFAULT 0 CHECK(late_delay_seconds BETWEEN 0 AND 900),
 retry_delay_seconds INT NOT NULL DEFAULT 30 CHECK(retry_delay_seconds BETWEEN 30 AND 900),
 max_retries INT NOT NULL DEFAULT 2 CHECK(max_retries BETWEEN 0 AND 5),
 catch_up_windows INT NOT NULL DEFAULT 6 CHECK(catch_up_windows BETWEEN 1 AND 24),
 next_window DATETIME(6) NULL,
 retry_after DATETIME(6) NULL,
 retries INT NOT NULL DEFAULT 0 CHECK(retries BETWEEN 0 AND 5),
 revision BIGINT NOT NULL DEFAULT 0 CHECK(revision>=0),
 PRIMARY KEY (application_id,binding_id,client_scope),
 FOREIGN KEY (application_id) REFERENCES applications(id),
 FOREIGN KEY (binding_id) REFERENCES application_connectors(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
