--liquibase formatted sql

--changeset qcs:m4-02-http-windows dbms:mysql runInTransaction:false
CREATE TABLE proactive_http_windows (
 application_id BIGINT NOT NULL,
 binding_id BIGINT NOT NULL,
 client_scope VARCHAR(64) NOT NULL,
 window_start DATETIME(6) NOT NULL,
 requests BIGINT NULL,
 client_errors BIGINT NULL,
 server_errors BIGINT NULL,
 decisions_json JSON NOT NULL,
 PRIMARY KEY (application_id,binding_id,client_scope,window_start),
 FOREIGN KEY (application_id) REFERENCES applications(id),
 FOREIGN KEY (binding_id) REFERENCES application_connectors(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
