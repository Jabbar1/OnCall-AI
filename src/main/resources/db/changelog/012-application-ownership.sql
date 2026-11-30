--liquibase formatted sql

--changeset qcs:ownership-01-application-contacts dbms:mysql runInTransaction:false
ALTER TABLE applications
 ADD COLUMN primary_contact VARCHAR(128) NULL,
 ADD COLUMN team_email VARCHAR(254) NULL;
