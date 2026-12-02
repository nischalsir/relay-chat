-- End-to-end encryption, step 3: encrypted edits and scheduled messages, and a list of what waits for each phone.

alter table private.scheduled_messages alter column body drop not null;
alter table private.scheduled_messages add column device int;
alter table private.scheduled_messages add column envelopes jsonb;
alter table private.scheduled_messages add constraint scheduled_body_or_envelopes check ((body is null) <> (envelopes is null));

-- Every phone in the chat but the sending one must get an envelope.
create function private.check_envelopes(conversation uuid, uid uuid, device int, envelopes jsonb) returns void
language plpgsql stable security definer set search_path = '' as $$
declare
  wanted text[];
  given text[];
begin
  perform private.require_device(uid, device);
  if envelopes is null or jsonb_typeof(envelopes) <> 'array' or jsonb_array_length(envelopes) not between 1 and 30 then
    raise exception 'invalid_message';
  end if;
  if not exists (select 1 from private.e2e_devices d join private.conversation_members m on m.user_id = d.user_id
      where m.conversation_id = conversation and d.user_id <> uid) then
    raise exception 'no_keys';
  end if;
  select coalesce(array_agg(k order by k), '{}') into wanted from (
    select d.user_id::text || ':' || d.device_id::text k
    from private.e2e_devices d join private.conversation_members m on m.user_id = d.user_id
    where m.conversation_id = conversation and not (d.user_id = uid and d.device_id = device)) s;
  select coalesce(array_agg(k order by k), '{}') into given from (
    select (e ->> 'user') || ':' || (e ->> 'device') k from jsonb_array_elements(envelopes) e) s;
  if wanted <> given then raise exception 'devices_changed'; end if;
  if exists (select 1 from jsonb_array_elements(envelopes) e
      where (e ->> 'kind') not in ('2', '3') or char_length(coalesce(e ->> 'body', '')) not between 1 and 100000) then
    raise exception 'invalid_message';
  end if;
end $$;

-- Messages that have an envelope waiting for this phone: new ones, edits and answers to "send it again".
create function private.e2e_pending(device int) returns setof uuid
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  perform private.require_device(uid, device);
  return query select e.message_id from private.message_envelopes e where e.user_id = uid and e.device_id = device limit 300;
end $$;

-- An edit of an encrypted message: new envelopes for every phone, under the same rules as other edits.
create function private.edit_encrypted(message uuid, device int, envelopes jsonb) returns public.message_card
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  m private.messages := private.require_message(message, uid);
  change bigint;
begin
  if m.sender_id is distinct from uid then raise exception 'not_allowed'; end if;
  perform private.check_can_reach(m.conversation_id, uid);
  perform private.check_envelopes(m.conversation_id, uid, device, envelopes);
  change := private.next_change(m.conversation_id);
  update private.messages x set edited_at = clock_timestamp(), change_seq = change
    where x.id = message and x.deleted_at is null and x.type = 'encrypted' and x.sent_at > now() - interval '24 hours'
    returning * into m;
  if not found then raise exception 'not_allowed'; end if;
  insert into private.message_envelopes (message_id, user_id, device_id, kind, body)
    select message, (e ->> 'user')::uuid, (e ->> 'device')::int, (e ->> 'kind')::smallint, e ->> 'body'
    from jsonb_array_elements(envelopes) e
    on conflict (message_id, user_id, device_id) do update set kind = excluded.kind, body = excluded.body;
  perform private.hint(m.conversation_id, 'message', change);
  return private.card(m, uid);
end $$;

-- Scheduled and encrypted now; the server only releases it on time.
create function private.schedule_encrypted(message uuid, conversation uuid, device int, envelopes jsonb, send_at timestamptz, reply_to uuid)
returns void language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if message is null or not private.is_member(conversation, uid) then raise exception 'not_found'; end if;
  perform private.check_can_reach(conversation, uid);
  if not private.all_accepted(conversation) then raise exception 'not_accepted'; end if;
  perform private.check_envelopes(conversation, uid, device, envelopes);
  if send_at is null or send_at < now() + interval '30 seconds' or send_at > now() + interval '1 year' then raise exception 'invalid_time'; end if;
  if (select count(*) from private.scheduled_messages s where s.sender_id = uid and s.failed is null) >= 100 then raise exception 'rate_limited'; end if;
  if exists (select 1 from private.messages m where m.id = message) then raise exception 'invalid_message'; end if;
  insert into private.scheduled_messages (id, conversation_id, sender_id, body, reply_to_id, send_at, device, envelopes)
    values (message, conversation, uid, null, reply_to, send_at, device, envelopes)
    on conflict (id) do update set envelopes = excluded.envelopes, device = excluded.device, send_at = excluded.send_at
      where private.scheduled_messages.sender_id = uid;
end $$;

create or replace function private.send_due() returns int
language plpgsql security definer set search_path = '' as $$
declare
  r private.scheduled_messages;
  sent int := 0;
begin
  for r in select s.* from private.scheduled_messages s where s.send_at <= now() and s.failed is null
      order by s.send_at limit 200 for update skip locked loop
    begin
      perform set_config('request.jwt.claims', json_build_object('sub', r.sender_id, 'role', 'authenticated')::text, true);
      perform private.post_message(r.id, r.conversation_id, case when r.envelopes is null then 'text' else 'encrypted' end, r.body, null,
        case when exists (select 1 from private.messages m where m.id = r.reply_to_id and m.conversation_id = r.conversation_id) then r.reply_to_id end, false);
      -- Encrypted when it was scheduled: its envelopes go to the phones that still exist.
      if r.envelopes is not null then
        update private.messages x set sender_device = r.device where x.id = r.id;
        insert into private.message_envelopes (message_id, user_id, device_id, kind, body)
          select r.id, (e ->> 'user')::uuid, (e ->> 'device')::int, (e ->> 'kind')::smallint, e ->> 'body'
          from jsonb_array_elements(r.envelopes) e
          where exists (select 1 from private.e2e_devices d where d.user_id = (e ->> 'user')::uuid and d.device_id = (e ->> 'device')::int);
      end if;
      delete from private.scheduled_messages s where s.id = r.id;
      sent := sent + 1;
    exception when others then
      update private.scheduled_messages s set failed = left(sqlerrm, 100) where s.id = r.id;
    end;
  end loop;
  perform set_config('request.jwt.claims', '', true);
  return sent;
end $$;

create function public.e2e_pending(device_id int) returns setof uuid
language sql security invoker set search_path = '' as $$ select * from private.e2e_pending($1) $$;
create function public.edit_encrypted(message_id uuid, device_id int, envelopes jsonb) returns setof public.message_card
language sql security invoker set search_path = '' as $$ select * from private.edit_encrypted($1, $2, $3) $$;
create function public.schedule_encrypted(message_id uuid, conversation_id uuid, device_id int, envelopes jsonb, send_at timestamptz,
  reply_to_id uuid default null) returns void
language sql security invoker set search_path = '' as $$ select private.schedule_encrypted($1, $2, $3, $4, $5, $6) $$;

revoke execute on function private.check_envelopes(uuid, uuid, int, jsonb), private.e2e_pending(int), private.edit_encrypted(uuid, int, jsonb),
  private.schedule_encrypted(uuid, uuid, int, jsonb, timestamptz, uuid), public.e2e_pending(int), public.edit_encrypted(uuid, int, jsonb),
  public.schedule_encrypted(uuid, uuid, int, jsonb, timestamptz, uuid) from public, anon, authenticated;
grant execute on function private.e2e_pending(int), private.edit_encrypted(uuid, int, jsonb),
  private.schedule_encrypted(uuid, uuid, int, jsonb, timestamptz, uuid), public.e2e_pending(int), public.edit_encrypted(uuid, int, jsonb),
  public.schedule_encrypted(uuid, uuid, int, jsonb, timestamptz, uuid) to authenticated;

-- What each phone understands. 1: encrypted text (0.11.0). 2: encrypted files, edits and scheduling. A phone only
-- sends encrypted to a chat whose phones all understand it, so nobody receives something they can't open.
alter table private.e2e_devices add column level smallint not null default 1;

create function private.e2e_set_level(device int, new_level int) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  perform private.require_device(uid, device);
  if new_level not between 1 and 100 then raise exception 'invalid_input'; end if;
  update private.e2e_devices d set level = new_level where d.user_id = uid and d.device_id = device and d.level <> new_level;
end $$;

drop function public.e2e_devices_of(uuid[]);
drop function private.e2e_devices_of(uuid[]);
create function private.e2e_devices_of(users uuid[]) returns table (user_id uuid, device_id int, registration_id int, identity_key text, level int)
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if cardinality(users) > 50 then raise exception 'invalid_input'; end if;
  return query select d.user_id, d.device_id, d.registration_id, d.identity_key, d.level::int from private.e2e_devices d
    where d.user_id = any (users) and private.may_see_keys(uid, d.user_id)
    order by d.user_id, d.device_id;
end $$;
create function public.e2e_devices_of(users uuid[]) returns table (user_id uuid, device_id int, registration_id int, identity_key text, level int)
language sql security invoker set search_path = '' as $$ select * from private.e2e_devices_of($1) $$;
create function public.e2e_set_level(device_id int, level int) returns void
language sql security invoker set search_path = '' as $$ select private.e2e_set_level($1, $2) $$;

revoke execute on function private.e2e_devices_of(uuid[]), public.e2e_devices_of(uuid[]), private.e2e_set_level(int, int),
  public.e2e_set_level(int, int) from public, anon, authenticated;
grant execute on function private.e2e_devices_of(uuid[]), public.e2e_devices_of(uuid[]), private.e2e_set_level(int, int),
  public.e2e_set_level(int, int) to authenticated;
