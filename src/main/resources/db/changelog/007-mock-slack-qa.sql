--liquibase formatted sql

--changeset qcs:m5-01-slack-question-routes dbms:mysql runInTransaction:false
CREATE TABLE slack_question_routes (
 workspace_id VARCHAR(32) NOT NULL,
 channel_id VARCHAR(32) NOT NULL,
 sender_user_id VARCHAR(32) NOT NULL,
 mention_user_id VARCHAR(32) NOT NULL,
 application_id BIGINT NOT NULL,
 client_scope VARCHAR(64) NOT NULL,
 actor_id VARCHAR(128) NOT NULL,
 ai_binding VARCHAR(128) NOT NULL,
 reply_binding VARCHAR(128) NOT NULL,
 enabled BOOLEAN NOT NULL DEFAULT FALSE CHECK (enabled IN (0,1)),
 PRIMARY KEY (workspace_id,channel_id,sender_user_id,mention_user_id),
 FOREIGN KEY (application_id) REFERENCES applications(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
