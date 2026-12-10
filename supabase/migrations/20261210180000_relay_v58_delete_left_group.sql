-- Someone who has left a group can still clear or delete that chat for themselves.
--
-- clear_chat took its change number from private.next_change, which refuses anyone who left a group (so they can't
-- change a chat they are no longer in). Clearing only hides the messages for oneself and takes the chat out of one's
-- own list, so it now takes the next change number directly. Everything else is as before.
create or replace function private.clear_chat(conversation uuid, remove boolean) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  change bigint;
begin
  if not private.is_member(conversation, uid) then raise exception 'not_found'; end if;
  insert into private.hidden_messages (user_id, message_id)
    select uid, m.id from private.messages m where m.conversation_id = conversation
    on conflict do nothing;
  delete from private.starred s where s.user_id = uid
    and s.message_id in (select m.id from private.messages m where m.conversation_id = conversation);
  update private.conversations c set change_counter = c.change_counter + 1
    where c.id = conversation returning c.change_counter into change;
  update private.messages m set change_seq = change where m.conversation_id = conversation;
  update private.conversation_members me set removed = coalesce(remove, false), pinned = case when remove then false else me.pinned end
    where me.conversation_id = conversation and me.user_id = uid;
  perform realtime.send(jsonb_build_object('conversation_id', conversation, 'change_seq', change), 'message', concat('user:', uid), true);
end $$;

-- Same access as before: signed-in people only, through public.clear_chat.
revoke execute on function private.clear_chat(uuid, boolean) from public, anon;
grant execute on function private.clear_chat(uuid, boolean) to authenticated;
