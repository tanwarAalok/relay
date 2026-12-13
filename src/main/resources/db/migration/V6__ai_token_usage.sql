-- Token usage of AI steps (both attempts when a repair was needed), and the run's total.
alter table steps add column input_tokens  int;
alter table steps add column output_tokens int;
alter table runs  add column ai_tokens_used bigint not null default 0;
