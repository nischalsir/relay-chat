-- Additive migration:
-- 1) Status notes audience ('friends' | 'close_friends')
-- 2) Dedicated E2E-encrypted Close Friends Story conversations via close_story_of

alter table private.status_notes
  add column if not exists audience text not null default 'friends'
  check (audience in ('friends', 'close_friends'));

alter table private.conversations
  add column if not exists close_story_of uuid references public.profiles(id);

create unique index if not exists conversations_close_story_of_key
  on private.conversations (close_story_of)
  where close_story_of is not null;

create or replace function private.set_status_note_v2(note text, note_audience text default 'friends')
returns void
language plpgsql
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  clean text := btrim(coalesce(note, ''));
  aud text := case when note_audience = 'close_friends' then 'close_friends' else 'friends' end;
begin
  if clean = '' then
    perform private.set_status_note('');
    return;
  end if;
  if char_length(clean) > 60 then
    raise exception 'invalid_text';
  end if;
  perform private.check_rate(uid, 'status_note', 20, interval '1 hour');
  insert into private.status_notes (user_id, text, audience, expires_at, updated_at)
  values (uid, clean, aud, now() + interval '24 hours', now())
  on conflict (user_id) do update
    set text = excluded.text,
        audience = excluded.audience,
        expires_at = excluded.expires_at,
        updated_at = excluded.updated_at;
end $function$;

create or replace function public.set_status_note_v2(note text, audience text default 'friends')
returns void
language sql
set search_path to ''
as $function$ select private.set_status_note_v2($1, $2) $function$;

create or replace function private.get_status_notes_v2()
returns table (user_id uuid, text text, audience text, expires_at timestamptz, updated_at timestamptz)
language plpgsql
stable
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
begin
  return query
    select n.user_id, n.text, n.audience, n.expires_at, n.updated_at
    from private.status_notes n
    where n.expires_at > now()
      and (
        n.user_id = uid
        or (
          exists (
            select 1 from private.friends f
            where (f.a = uid and f.b = n.user_id) or (f.b = uid and f.a = n.user_id)
          )
          and not private.is_blocked_between(uid, n.user_id)
          and (
            n.audience = 'friends'
            or exists (
              select 1 from private.close_friends cf
              where cf.user_id = n.user_id and cf.friend_id = uid
            )
          )
        )
      )
    order by (n.user_id = uid) desc, n.updated_at desc;
end $function$;

create or replace function public.get_status_notes_v2()
returns table (user_id uuid, text text, audience text, expires_at timestamptz, updated_at timestamptz)
language sql
stable
set search_path to ''
as $function$ select * from private.get_status_notes_v2() $function$;

create or replace function private.get_status_notes()
returns table (user_id uuid, text text, expires_at timestamptz, updated_at timestamptz)
language sql
stable
set search_path to ''
as $function$ select user_id, text, expires_at, updated_at from private.get_status_notes_v2() $function$;

create or replace function private.stories_owner_only()
returns trigger
language plpgsql
security definer
set search_path to ''
as $function$
declare
  owner uuid := (select coalesce(c.story_of, c.close_story_of) from private.conversations c where c.id = new.conversation_id);
begin
  if owner is not null and (new.sender_id is distinct from owner or new.type <> 'encrypted') then
    raise exception 'not_allowed';
  end if;
  return new;
end $function$;

create or replace function private.inbox_of(uid uuid, story boolean)
returns setof public.inbox_card
language sql
stable
security definer
set search_path to ''
as $function$
    select c.id, c.type, c.change_counter,
      p.id, p.username, p.display_name, p.avatar_path,
      case when c.type <> 'direct' then coalesce(g.delivered, 0) else coalesce(case when o.accepted then o.last_delivered_seq end, 0) end,
      case when c.type <> 'direct' then coalesce(g.seen, 0) else coalesce(case when o.accepted then o.shared_read_seq end, 0) end,
      l.card,
      (select count(*)::int from (
        select 1 from private.messages u
        where u.conversation_id = c.id and u.seq > me.last_read_seq and u.deleted_at is null
          and u.seq <= coalesce(me.left_seq, u.seq)
          and u.sender_id is distinct from uid
          and not exists (select 1 from private.hidden_messages h where h.user_id = uid and h.message_id = u.id)
        limit 100) x),
      me.pinned, me.archived, me.muted_until, me.accepted, coalesce(o.accepted, true), me.nickname, c.pinned_message_id, c.disappear_seconds,
      case when c.close_story_of is not null then 'close_friends' else c.title end,
      case when c.type = 'group' or c.story_of = uid or c.close_story_of = uid then (select array_agg(a.user_id order by a.joined_at, a.user_id)
        from private.conversation_members a where a.conversation_id = c.id and a.left_seq is null and not a.declined) end,
      me.admin, me.left_seq is not null
    from private.conversation_members me
    join private.conversations c on c.id = me.conversation_id
    left join private.conversation_members o on o.conversation_id = c.id and o.user_id <> uid and c.type = 'direct'
    left join public.profiles p on p.id = coalesce(o.user_id, c.story_of, c.close_story_of)
    left join lateral (
      select min(x.last_delivered_seq) delivered, min(x.shared_read_seq) seen from private.conversation_members x
      where c.type = 'group' and x.conversation_id = c.id and x.user_id <> uid and x.left_seq is null) g on true
    left join lateral (
      select to_jsonb(private.card(m, uid)) as card from private.messages m
      where m.conversation_id = c.id and m.seq <= coalesce(me.left_seq, m.seq)
        and not exists (select 1 from private.hidden_messages h where h.user_id = uid and h.message_id = m.id)
      order by m.seq desc limit 1) l on true
    where me.user_id = uid and not me.declined and (c.type = 'story') = story
      and (story or c.last_message_at is not null or me.accepted)
      and (story or not me.removed or l.card is not null)
$function$;

create or replace function private.my_close_story()
returns uuid
language plpgsql
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  story uuid;
  cur_seq bigint;
begin
  select c.id, c.change_counter into story, cur_seq from private.conversations c where c.close_story_of = uid;
  if story is null then
    insert into private.conversations (type, close_story_of, title, disappear_seconds)
    values ('story', uid, 'close_friends', 86400)
    on conflict (close_story_of) where close_story_of is not null do nothing
    returning id, change_counter into story, cur_seq;
    if story is null then
      select c.id, c.change_counter into story, cur_seq from private.conversations c where c.close_story_of = uid;
    end if;
    insert into private.conversation_members (conversation_id, user_id, accepted, admin, declined, left_seq)
    values (story, uid, true, true, false, null)
    on conflict (conversation_id, user_id) do update set accepted = true, admin = true, declined = false, left_seq = null;
  end if;

  update private.conversation_members m
  set declined = true, left_seq = coalesce(m.left_seq, coalesce(cur_seq, 0))
  where m.conversation_id = story
    and m.user_id <> uid
    and not exists (
      select 1 from private.close_friends cf
      where cf.user_id = uid and cf.friend_id = m.user_id
        and exists (
          select 1 from private.friends f
          where (f.a = uid and f.b = cf.friend_id) or (f.b = uid and f.a = cf.friend_id)
        )
    );

  insert into private.conversation_members (conversation_id, user_id, accepted, declined, left_seq)
    select story, cf.friend_id, true, false, null
    from private.close_friends cf
    where cf.user_id = uid
      and exists (
        select 1 from private.friends f
        where (f.a = uid and f.b = cf.friend_id) or (f.b = uid and f.a = cf.friend_id)
      )
      and cf.friend_id <> private.relay_id()
    on conflict (conversation_id, user_id) do update
      set accepted = true, declined = false, left_seq = null;

  return story;
end $function$;

create or replace function public.my_close_story()
returns uuid
language sql
set search_path to ''
as $function$ select private.my_close_story() $function$;

create or replace function private.set_close_friend_v2(target uuid, is_close boolean)
returns void
language plpgsql
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  cf_story uuid;
  cur_seq bigint;
begin
  perform private.set_close_friend(target, is_close);
  select c.id, c.change_counter into cf_story, cur_seq from private.conversations c where c.close_story_of = uid;
  if cf_story is not null then
    if is_close and target <> private.relay_id() then
      insert into private.conversation_members (conversation_id, user_id, accepted, declined, left_seq)
      values (cf_story, target, true, false, null)
      on conflict (conversation_id, user_id) do update
        set accepted = true, declined = false, left_seq = null;
    else
      update private.conversation_members
      set declined = true, left_seq = coalesce(left_seq, coalesce(cur_seq, 0))
      where conversation_id = cf_story and user_id = target;
    end if;
  end if;
end $function$;

create or replace function public.set_close_friend_v2(friend_id uuid, close boolean)
returns void
language sql
set search_path to ''
as $function$ select private.set_close_friend_v2($1, $2) $function$;

grant execute on function private.set_status_note_v2(text, text) to authenticated;
grant execute on function public.set_status_note_v2(text, text) to authenticated;
grant execute on function private.get_status_notes_v2() to authenticated;
grant execute on function public.get_status_notes_v2() to authenticated;
grant execute on function private.my_close_story() to authenticated;
grant execute on function public.my_close_story() to authenticated;
grant execute on function private.set_close_friend_v2(uuid, boolean) to authenticated;
grant execute on function public.set_close_friend_v2(uuid, boolean) to authenticated;
