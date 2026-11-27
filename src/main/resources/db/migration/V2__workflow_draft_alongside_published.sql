-- Draft-alongside-published: a workflow keeps the definition its triggers run
-- (published_definition) and, separately, an optional work-in-progress draft
-- (draft_definition). Editing never takes a published workflow offline; publishing
-- validates the draft and promotes it. Status is derived, so it can't disagree with the data.

alter table workflows rename column definition to published_definition;
alter table workflows alter column published_definition drop not null;
alter table workflows add column draft_definition jsonb;

-- existing drafts move into the draft column before status is dropped
update workflows
   set draft_definition = published_definition,
       published_definition = null
 where status = 'DRAFT';

alter table workflows drop column status;

alter table workflows
    add constraint workflows_has_definition
    check (published_definition is not null or draft_definition is not null);
