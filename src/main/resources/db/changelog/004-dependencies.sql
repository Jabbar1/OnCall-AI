--liquibase formatted sql

--changeset qcs:m4-01-dependencies dbms:mysql runInTransaction:false
CREATE TABLE dependency_edges (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 environment_id BIGINT NOT NULL,
 client_scope VARCHAR(64) NOT NULL,
 source_type VARCHAR(16) NOT NULL,
 source_key VARCHAR(128) NOT NULL,
 target_type VARCHAR(16) NOT NULL,
 target_key VARCHAR(128) NOT NULL,
 provenance VARCHAR(16) NOT NULL,
 recorded_at DATETIME(6) NOT NULL,
 UNIQUE(environment_id,client_scope,source_type,source_key,target_type,target_key),
 INDEX ix_dependency_reverse(environment_id,client_scope,target_type,target_key,id),
 FOREIGN KEY (environment_id) REFERENCES environments(id),
 CHECK (source_type IN ('APPLICATION','QUEUE','DATABASE','EXTERNAL_API')),
 CHECK (target_type IN ('APPLICATION','QUEUE','DATABASE','EXTERNAL_API')),
 CHECK (provenance IN ('MANUAL','INFERRED','OBSERVED','OWNER_VERIFIED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
