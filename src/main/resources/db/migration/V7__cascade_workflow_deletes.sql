-- Deleting a workflow removes its run history with it: runs, their steps and approvals.
-- The application refuses the delete while any of the workflow's runs is still active.
alter table runs drop constraint runs_workflow_id_fkey,
    add constraint runs_workflow_id_fkey foreign key (workflow_id) references workflows (id) on delete cascade;
alter table steps drop constraint steps_run_id_fkey,
    add constraint steps_run_id_fkey foreign key (run_id) references runs (id) on delete cascade;
alter table approvals drop constraint approvals_run_id_fkey,
    add constraint approvals_run_id_fkey foreign key (run_id) references runs (id) on delete cascade;
alter table steps drop constraint steps_approval_id_fkey,
    add constraint steps_approval_id_fkey foreign key (approval_id) references approvals (id) on delete cascade;
