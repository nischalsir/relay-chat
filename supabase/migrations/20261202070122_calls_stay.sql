-- Calls cannot be deleted for everyone: only for oneself (the owner's rule).
create or replace function private.unsend_message(message uuid) returns public.message_card
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  m private.messages := private.require_message(message, uid);
  change bigint;
begin
  if m.sender_id is distinct from uid then raise exception 'not_allowed'; end if;
  -- A call stays in the chat for both; each person can only remove it for themselves.
  if m.type in ('call', 'notice') then raise exception 'not_allowed'; end if;
  if m.deleted_at is not null then return private.card(m, uid); end if;
  change := private.next_change(m.conversation_id);
  delete from private.message_reactions r where r.message_id = message;
  update private.messages x
    set text = null, reply_to_id = null, forwarded = false, edited_at = null,
        deleted_at = clock_timestamp(), change_seq = change
    where x.id = message returning * into m;
  -- Replies that quoted it must be fetched again without the quote.
  update private.messages x set change_seq = change where x.reply_to_id = message;
  perform private.hint(m.conversation_id, 'message', change);
  return private.card(m, uid);
end $$;
