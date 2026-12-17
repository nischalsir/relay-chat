-- A deleted account looks and behaves like Instagram's: a blank person photo, never "Active now", and messages
-- to it still send (they wait undelivered; the account cannot fetch them unless it is kept). Calls, gifts and friend
-- requests stay refused.

-- The photo field carries a marker the app draws as a blank person; reactivating restores the real photo.
create or replace function pg_temp.patch(fn regprocedure, pattern text, replacement text) returns void
language plpgsql as $$
declare
  before text := pg_get_functiondef(fn);
  after text := regexp_replace(before, pattern, replacement);
begin
  if after = before then raise exception 'patch did not apply to %', fn; end if;
  execute after;
end $$;

select pg_temp.patch('private.deactivate(uuid)',
  'avatar_path = null, cover_path = null',
  'avatar_path = ''relay:deactivated'', cover_path = null');
select pg_temp.patch('private.deactivate(uuid)',
  E'delete from private.devices where user_id = uid;\n',
  E'delete from private.devices where user_id = uid;\n  delete from private.last_seen where user_id = uid;\n');

-- Accounts already deactivated get the marker too.
update public.profiles p set avatar_path = 'relay:deactivated'
  from private.deactivations d where d.user_id = p.id and p.avatar_path is null;
delete from private.last_seen l using private.deactivations d where d.user_id = l.user_id;

-- Never online.
select pg_temp.patch('private.can_see_presence(uuid,uuid)',
  E'and not private.is_blocked_between\\(viewer, target\\)',
  E'and not private.is_blocked_between(viewer, target)\n    and not private.is_deactivated(target)');
select pg_temp.patch('private.may_send(text,text)',
  E'and \\(select s.share_last_seen from public.user_settings s where s.user_id = \\(select auth.uid\\(\\)\\)\\)',
  E'and (select s.share_last_seen from public.user_settings s where s.user_id = (select auth.uid()))\n      and not private.is_deactivated((select auth.uid()))');

-- Messages send again: drop the guards v85 added to the send functions and to opening the chat.
select pg_temp.patch('private.post_message(uuid,uuid,text,text,jsonb,uuid,boolean)',
  E'\n  perform private.refuse_deactivated_peer\\(conversation\\);', '');
select pg_temp.patch('private.send_text(uuid,uuid,text,uuid,jsonb)',
  E'\n  perform private.refuse_deactivated_peer\\(conversation\\);', '');
select pg_temp.patch('private.send_encrypted(uuid,uuid,integer,jsonb,uuid,boolean,jsonb)',
  E'\n  perform private.refuse_deactivated_peer\\(conversation\\);', '');
select pg_temp.patch('private.open_direct_conversation(uuid)',
  E'\n  if private.is_deactivated\\(other\\) then raise exception ''account_deactivated''; end if;', '');
drop function private.refuse_deactivated_peer(uuid);
