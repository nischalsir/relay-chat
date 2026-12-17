-- A deactivated account can't be reached: no new chat, message, call, gift or friend request to it, and it is
-- left out of search and contact matching. Group chats keep working. Each function below is the live one with one
-- guard added; the patch stops the migration if a function no longer looks as expected.

create or replace function private.refuse_deactivated_peer(conversation uuid) returns void
language plpgsql stable security definer set search_path = '' as $$
begin
  if exists (
    select 1 from private.conversations c
      join private.conversation_members m on m.conversation_id = c.id
     where c.id = conversation and c.type = 'direct'
       and m.user_id <> (select auth.uid())
       and private.is_deactivated(m.user_id)
  ) then
    raise exception 'account_deactivated';
  end if;
end $$;
revoke all on function private.refuse_deactivated_peer(uuid) from public, anon, authenticated;

create function pg_temp.patch(fn regprocedure, pattern text, replacement text) returns void
language plpgsql as $$
declare
  before text := pg_get_functiondef(fn);
  after text := regexp_replace(before, pattern, replacement);
begin
  if after = before then raise exception 'patch did not apply to %', fn; end if;
  execute after;
end $$;

-- Sending into a direct chat with a deactivated account.
select pg_temp.patch('private.post_message(uuid,uuid,text,text,jsonb,uuid,boolean)',
  E'\\nbegin\\n', E'\nbegin\n  perform private.refuse_deactivated_peer(conversation);\n');
select pg_temp.patch('private.send_text(uuid,uuid,text,uuid,jsonb)',
  E'\\nbegin\\n', E'\nbegin\n  perform private.refuse_deactivated_peer(conversation);\n');
select pg_temp.patch('private.send_encrypted(uuid,uuid,integer,jsonb,uuid,boolean,jsonb)',
  E'\\nbegin\\n', E'\nbegin\n  perform private.refuse_deactivated_peer(conversation);\n');

-- Reaching a deactivated account directly.
select pg_temp.patch('private.open_direct_conversation(uuid)',
  E'\\nbegin\\n', E'\nbegin\n  if private.is_deactivated(other) then raise exception ''account_deactivated''; end if;\n');
select pg_temp.patch('private.add_friend(uuid)',
  E'\\nbegin\\n', E'\nbegin\n  if private.is_deactivated(target) then raise exception ''account_deactivated''; end if;\n');
select pg_temp.patch('private.start_call(uuid,uuid,boolean,text)',
  E'\\nbegin\\n', E'\nbegin\n  if private.is_deactivated(other) then raise exception ''account_deactivated''; end if;\n');
select pg_temp.patch('private.send_star_gift_v2(uuid,text,integer,uuid,text,uuid)',
  E'\\nbegin\\n', E'\nbegin\n  if private.is_deactivated(p_recipient) then raise exception ''account_deactivated''; end if;\n');

-- Finding a deactivated account.
select pg_temp.patch('private.search_users(text)',
  'and p\.id <> uid and not private\.is_blocked_between\(uid, p\.id\)',
  'and p.id <> uid and not private.is_blocked_between(uid, p.id) and not private.is_deactivated(p.id)');
select pg_temp.patch('private.match_contacts(text[])',
  'and n\.discoverable\n',
  E'and n.discoverable\n      and not private.is_deactivated(n.user_id)\n');
