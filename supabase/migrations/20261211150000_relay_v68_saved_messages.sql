-- Relay v68: Saved messages, a private chat with yourself for notes, links and files.
--
-- NOT APPLIED to the live database. Apply after v67 (channels), which already allows the 'saved' chat type,
-- keeps its files and leaves it out of the inbox of apps older than 2.5.0.
--
-- A saved chat has one member, its owner. Nobody else can join it, so nothing in it is pushed or receipted.
-- Its messages are stored on the server, so every phone of the owner sees them; they are not end-to-end encrypted.

create unique index if not exists conversations_one_saved on private.conversations (created_by) where type = 'saved';

create or replace function private.open_saved_messages() returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  result uuid;
begin
  select c.id into result from private.conversations c where c.type = 'saved' and c.created_by = uid;
  if found then
    update private.conversation_members m set removed = false, archived = false
      where m.conversation_id = result and m.user_id = uid and (m.removed or m.archived);
    return result;
  end if;
  perform private.check_rate(uid, 'open_saved_messages', 10, interval '1 hour');
  insert into private.conversations (type, created_by) values ('saved', uid)
    on conflict (created_by) where type = 'saved' do nothing returning id into result;
  if result is null then
    select c.id into result from private.conversations c where c.type = 'saved' and c.created_by = uid;
  else
    insert into private.conversation_members (conversation_id, user_id, accepted) values (result, uid, true);
  end if;
  return result;
end $$;

-- Nobody can be added to a saved chat: it is its owner's alone.
create or replace function private.saved_owner_only() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if exists (select 1 from private.conversations c where c.id = new.conversation_id and c.type = 'saved'
      and c.created_by is distinct from new.user_id) then
    raise exception 'not_allowed';
  end if;
  return new;
end $$;

drop trigger if exists saved_owner_only on private.conversation_members;
create trigger saved_owner_only before insert or update of user_id on private.conversation_members
  for each row execute function private.saved_owner_only();

create or replace function public.open_saved_messages() returns uuid
language sql security invoker set search_path = '' as $$ select private.open_saved_messages() $$;

revoke all on function private.open_saved_messages() from public, anon, authenticated;
grant execute on function private.open_saved_messages() to authenticated;
revoke all on function public.open_saved_messages() from public, anon, authenticated;
grant execute on function public.open_saved_messages() to authenticated;
revoke all on function private.saved_owner_only() from public, anon, authenticated;
