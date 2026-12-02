-- Removing calls from one's own call history. The other person's history and the call entries in the chat stay.
create table private.hidden_calls (
  user_id uuid not null references auth.users (id) on delete cascade,
  call_id uuid not null references private.calls (id) on delete cascade,
  primary key (user_id, call_id)
);
create index hidden_calls_call on private.hidden_calls (call_id);
alter table private.hidden_calls enable row level security;

create or replace function private.get_calls(max_rows int) returns setof public.call_card
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  return query select (private.call_card(c, uid)).* from (
      (select x.* from private.calls x where x.caller_id = uid and x.state = 'ended'
        and not exists (select 1 from private.hidden_calls h where h.user_id = uid and h.call_id = x.id)
        order by x.created_at desc limit 100)
      union all
      (select x.* from private.calls x where x.callee_id = uid and x.state = 'ended'
        and not exists (select 1 from private.hidden_calls h where h.user_id = uid and h.call_id = x.id)
        order by x.created_at desc limit 100)
    ) k join private.calls c on c.id = k.id
    order by c.created_at desc limit least(greatest(coalesce(max_rows, 100), 1), 100);
end $$;

-- Some calls, or (with null) every finished call. Only one's own calls; a call still going on stays.
create function private.delete_calls(calls uuid[]) returns int
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  n int;
begin
  if calls is not null and cardinality(calls) > 500 then raise exception 'invalid_input'; end if;
  perform private.check_rate(uid, 'delete_calls', 60, interval '1 hour');
  insert into private.hidden_calls (user_id, call_id)
    select uid, c.id from private.calls c
    where (c.caller_id = uid or c.callee_id = uid) and c.state = 'ended'
      and (calls is null or c.id = any (calls))
    on conflict do nothing;
  get diagnostics n = row_count;
  return n;
end $$;

create function public.delete_calls(call_ids uuid[] default null) returns int
language sql security invoker set search_path = '' as $$ select private.delete_calls($1) $$;

revoke execute on function private.delete_calls(uuid[]), public.delete_calls(uuid[]) from public, anon, authenticated;
grant execute on function private.delete_calls(uuid[]), public.delete_calls(uuid[]) to authenticated;
