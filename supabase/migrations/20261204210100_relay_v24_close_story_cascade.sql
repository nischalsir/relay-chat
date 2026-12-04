-- Destructive-DDL companion to 20261204210000_relay_v24_audit_integrity_fixes.sql
-- Run once in Supabase SQL Editor (or via `supabase db push`) to finish account-deletion cascade
-- and automatic close_friends / close_story_of row cleanup on unfriend/block.

alter table private.conversations
  drop constraint if exists conversations_close_story_of_fkey,
  add constraint conversations_close_story_of_fkey
    foreign key (close_story_of) references public.profiles(id) on delete cascade;

create or replace function private.stories_follow_friends()
returns trigger
language plpgsql
security definer
set search_path to ''
as $function$
begin
  if private.relay_id() in (coalesce(new.a, old.a), coalesce(new.b, old.b)) then return null; end if;
  if tg_op = 'INSERT' then
    insert into private.conversation_members (conversation_id, user_id, accepted)
      select c.id, case when c.story_of = new.a then new.b else new.a end, true
      from private.conversations c where c.story_of in (new.a, new.b)
      on conflict do nothing;
    return null;
  end if;
  delete from private.close_friends cf
    where (cf.user_id = old.a and cf.friend_id = old.b)
       or (cf.user_id = old.b and cf.friend_id = old.a);
  delete from private.conversation_members m using private.conversations c
    where m.conversation_id = c.id
      and (
        (c.story_of = old.a and m.user_id = old.b)
        or (c.story_of = old.b and m.user_id = old.a)
        or (c.close_story_of = old.a and m.user_id = old.b)
        or (c.close_story_of = old.b and m.user_id = old.a)
      );
  return null;
end $function$;
