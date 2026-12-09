-- Relay v47: allow story owners to post standard authenticated media/text stories
-- (in addition to legacy encrypted stories) so active 24h stories remain viewable after
-- logging out and logging back in, switching accounts, or adding friends.

create or replace function private.stories_owner_only()
returns trigger
language plpgsql
security definer
set search_path to ''
as $function$
declare
  owner uuid := (select coalesce(c.story_of, c.close_story_of) from private.conversations c where c.id = new.conversation_id);
begin
  if owner is not null and (
    new.sender_id is distinct from owner
    or new.type not in ('image', 'video', 'text', 'encrypted')
  ) then
    raise exception 'not_allowed';
  end if;
  return new;
end $function$;
