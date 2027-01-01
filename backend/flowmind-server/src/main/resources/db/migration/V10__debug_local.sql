alter table workflow_run add column debug_local boolean not null default false
    check (not debug_local or run_type = 'DEBUG');
