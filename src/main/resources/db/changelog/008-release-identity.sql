--liquibase formatted sql

--changeset qcs:m6-01-release-builds dbms:mysql runInTransaction:false
CREATE TABLE release_builds (
 application_id BIGINT NOT NULL,
 client_scope VARCHAR(64) NOT NULL,
 image_digest CHAR(71) NOT NULL,
 commit_sha CHAR(40) NOT NULL,
 build_id VARCHAR(128) NOT NULL,
 PRIMARY KEY (application_id,client_scope,image_digest),
 UNIQUE(application_id,client_scope,build_id),
 FOREIGN KEY (application_id) REFERENCES applications(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

--changeset qcs:m6-02-release-snapshots dbms:mysql runInTransaction:false
CREATE TABLE release_snapshots (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 application_id BIGINT NOT NULL,
 client_scope VARCHAR(64) NOT NULL,
 observation_id VARCHAR(128) NOT NULL,
 source VARCHAR(16) NOT NULL CHECK (source IN ('EVENTBRIDGE','RECONCILE')),
 observed_at DATETIME(6) NOT NULL,
 running_tasks JSON NOT NULL,
 UNIQUE(application_id,client_scope,observation_id),
 INDEX ix_release_current(application_id,client_scope,observed_at,id),
 FOREIGN KEY (application_id) REFERENCES applications(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
