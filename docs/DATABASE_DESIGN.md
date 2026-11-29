# MySQL logical schema and migration plan
Dedicated schema, InnoDB/utf8mb4, UTC DATETIME(6), Liquibase forward migrations. BIGINT surrogate PKs unless natural key specified. Foreign keys for relational IDs, unique external keys; JSON only validated provider/config data. No credentials, raw logs or unapproved source. All config revisioned; audit safe metadata. M1 app package owns persistence and migrations; core accesses repository ports.

| M1 table | Columns and constraints (in addition to id PK) |
|---|---|
| environments | key UNIQUE, enabled, revision |
| application_profiles | key UNIQUE, defaults_json, revision |
| applications | service_key, environment_id FK, profile_id nullable FK, owner_team, enabled, mode, revision; UNIQUE(service_key,environment_id) |
| connector_types | type_key UNIQUE, schema_version, operations_json |
| connector_instances | type_id FK, instance_key UNIQUE, endpoint_ref, secret_ref, enabled, config_json, revision |
| application_connectors | application_id FK, instance_id FK, binding_key, enabled, mapping_json, revision; UNIQUE(app,binding_key) |
| feature_definitions | feature_key PK, default_enabled, schema_version, description |
| feature_overrides | scope_type, scope_key, feature_key FK, enabled, config_json, revision; UNIQUE(scope_type,scope_key,feature_key) |
| global_settings | setting_key PK, value_json, revision |
| configuration_audit | actor_id, resource_type, resource_key, action, safe_before_json, safe_after_json, occurred_at |
| operational_events | source_instance, external_id, app_id nullable FK, event_type, occurred_at, received_at, status, sanitized_payload_json, attempts, lease_until; UNIQUE(source_instance,external_id) |
| outbox | idempotency_key UNIQUE, type, sanitized_payload_json, state, attempts, next_attempt_at, lease_until, created_at |

Canonical scope keys validated transactionally; GLOBAL uses `*`. Deny settings separate from inherited overrides. Secrets Manager references only. Index events by state/lease and app/time; outbox by state/next attempt. No cascade deletion of audit; disable/archive config.

| Later milestone | Tables (logical columns; finalize DDL then) |
|---|---|
| M3 | incidents(app_id,scope_key,fingerprint,state,severity,root_cause_status,owner,revision); incident_events(incident_id,event_id unique pair); evidence(incident_id,source,source_ref,observed_at,sanitized_summary,scope_key,content_hash); investigations(incident_id,workflow_version,config_revision,state,started_at,finished_at); investigation_steps(investigation_id,ordinal,step_key,status,evidence_refs,error_code) |
| M4 | dependency_nodes(node_key unique,kind,app_id nullable); service_dependencies(source_node_id,target_node_id,type,provenance,verification_status,first_seen,last_seen,enabled, unique edge/type/source); metric_definitions(app_id,binding_id,template_key,unit,labels_json); metric_baselines(metric_id,scope_key,bucket,sample_count,stats_json); monitoring_policies(app_id,feature_key,interval,lookback,thresholds_json); client_scopes(app_id,scope_key,enabled) |
| M5 | ai_runs(investigation_id,provider,model,prompt_version,contract_version,input_evidence_refs,output_json,token_counts,status); tool_audit(investigation_id,operation_key,scope_key,status,latency_ms) |
| M6 | builds(repo_key,jenkins_job,build_number,git_sha,image_digest,completed_at); deployments(app_id,ecs_service_arn,deployment_key,task_revision,status,started_at,completed_at); deployment_artifacts(deployment_id,image_digest,build_id nullable,mapping_status); unique job/build and app/deployment |
| M7 | workflow_definitions(workflow_key,version,steps_json); query_templates(template_key,version,provider_type,query_text,parameter_schema); report_definitions(report_key,schedule,timezone,config_json,enabled); report_runs(report_id,scheduled_at,status,output_ref,unique report/time); escalation_policies(app_id,severity,config_json); oncall_roster(team,actor_id,start_at,end_at); incident_feedback(incident_id,actor_id,assessment,verified_resolution); knowledge_articles(incident_id,approved_by,version,sanitized_text,status) |

Define PKs/FKs and indexes for app/scope/state, evidence incident/time, dependency endpoints, deployment app/time and report due state. Full-text approved knowledge retrieval first, no vector store. Retention per security approval. Use MySQL Testcontainers, not H2 substitute. M1 clean migrate/restart, FK/unique violations, revision conflict, audit and transaction rollback. Executable migration: src/main/resources/db/changelog/db.changelog-master.xml. See ADR-013 and PROGRESS.md for implementation scope and actual verification.
