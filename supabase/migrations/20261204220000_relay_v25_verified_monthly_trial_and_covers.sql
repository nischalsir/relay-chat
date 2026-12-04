-- Relay v25: Monthly Verified subscriptions with 1-month free trial, auto-expiry,
-- Verified perk server enforcement (3-day username cooldown, 300-char bio, 120-char notes),
-- and FREE profile cover photos (covers bucket + set_cover + get_profile_v2).

alter table public.profiles add column if not exists verified_until timestamptz;
alter table public.profiles add column if not exists verification_trial_used boolean not null default false;
alter table public.profiles add column if not exists verification_expiry_notified_at timestamptz;
alter table public.profiles add column if not exists cover_path text;

create index if not exists profiles_verified_until_idx
  on public.profiles (verified_until)
  where verified_at is not null;

create or replace function private.is_verified_active(uid uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (
    select 1 from public.profiles p
    where p.id = uid
      and (p.official or (p.verified_at is not null and (p.verified_until is null or p.verified_until > now())))
  )
$$;

create or replace function private.relay_names() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if new.id = private.relay_id() then return new; end if;
  if tg_op = 'UPDATE' and (new.official is distinct from old.official) and current_setting('relay.badge', true) is distinct from 'on' then
    raise exception 'not_allowed';
  end if;
  if new.official and current_setting('relay.badge', true) is distinct from 'on' then raise exception 'not_allowed'; end if;
  if tg_op = 'UPDATE' and (
      new.verified_at is distinct from old.verified_at
      or new.verified_until is distinct from old.verified_until
      or new.verification_trial_used is distinct from old.verification_trial_used
    ) and current_setting('relay.badge', true) is distinct from 'on' then
    raise exception 'not_allowed';
  end if;
  if new.username is distinct from (case when tg_op = 'UPDATE' then old.username end)
      and private.reserved_username(new.username) then
    raise exception 'username_taken';
  end if;
  if new.display_name is distinct from (case when tg_op = 'UPDATE' then old.display_name end)
      and private.looks_official(new.display_name) then
    raise exception 'invalid_display_name';
  end if;
  return new;
end $$;

create or replace function private.relay_set_badge(uid uuid, verified boolean) returns void
language plpgsql security definer set search_path = '' as $$
begin
  perform set_config('relay.badge', 'on', true);
  if verified then
    update public.profiles p
       set verified_at = coalesce(p.verified_at, now()),
           verified_until = greatest(coalesce(p.verified_until, now()), now()) + interval '1 month',
           verification_trial_used = true,
           verification_expiry_notified_at = null
     where p.id = uid;
  else
    update public.profiles p
       set verified_at = null,
           verified_until = null,
           verification_expiry_notified_at = null
     where p.id = uid;
  end if;
  perform set_config('relay.badge', 'off', true);
end $$;

create or replace function private.relay_claim_trial() returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  prof public.profiles;
  until_ts timestamptz := now() + interval '1 month';
begin
  perform private.check_rate(uid, 'relay_trial', 5, interval '1 hour');
  select p.* into prof from public.profiles p where p.id = uid for update;
  if prof.id is null then raise exception 'not_found'; end if;
  if prof.official or (prof.verified_at is not null and (prof.verified_until is null or prof.verified_until > now())) then
    raise exception 'already_verified';
  end if;
  if prof.verification_trial_used then
    raise exception 'trial_already_used';
  end if;

  perform set_config('relay.badge', 'on', true);
  update public.profiles p
     set verified_at = now(),
         verified_until = until_ts,
         verification_trial_used = true,
         verification_expiry_notified_at = null
   where p.id = uid;
  perform set_config('relay.badge', 'off', true);

  perform private.relay_log(uid, 'verification_trial_claimed', uid, null, jsonb_build_object('until', until_ts));
  perform private.relay_say(uid,
    E'Welcome to Relay Verified! \U0001F389\nYour free 1-month trial is now active until ' ||
      to_char(until_ts at time zone 'UTC', 'Mon DD, YYYY') ||
      E'. Enjoy your blue badge, exclusive themes, custom wallpapers, custom app icons, 60s video stories, 120-char notes, and more!\nAfter 1 month, you can renew anytime right here in Relay chat.',
    jsonb_build_object('k', 'verification', 'stage', 'approved'));

  return jsonb_build_object('verified', true, 'verifiedUntil', until_ts);
end $$;

create or replace function public.relay_claim_trial() returns jsonb
language sql security invoker set search_path = '' as $$ select private.relay_claim_trial() $$;

create or replace function private.relay_start_verification(uid uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  open_one private.relay_verifications;
  request uuid;
  prof public.profiles;
begin
  select p.* into prof from public.profiles p where p.id = uid;
  if prof.id is not null and not prof.verification_trial_used
      and not (prof.verified_at is not null and (prof.verified_until is null or prof.verified_until > now())) then
    perform private.relay_say(uid,
      E'Good news! As a first-time user, you can try Relay Verified free for 1 full month — no payment required.\nTap below to activate your free month instantly, or after 1 month you can renew with our standard monthly payment.',
      jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('Try free for 1 month', 'Pay for 1 month')));
    return;
  end if;

  select v.* into open_one from private.relay_verifications v
    where v.user_id = uid and v.status in ('awaiting_payment', 'pending', 'needs_more');
  if open_one.id is not null and open_one.status = 'pending' then
    perform private.relay_say(uid, 'Your receipt is with the Relay team for review. We''ll message you here as soon as it''s checked.',
      jsonb_build_object('k', 'verification', 'stage', 'pending', 'request', open_one.id));
    return;
  end if;
  if not private.verification_open() then
    perform private.relay_say(uid, private.relay_text('not_open'), jsonb_build_object('k', 'auto'));
    return;
  end if;
  request := open_one.id;
  if request is null then
    insert into private.relay_verifications (user_id, fee, currency)
      select uid, (s.data ->> 'fee')::numeric, s.data ->> 'currency' from private.relay_settings s
      returning id into request;
    perform private.relay_log(null, 'verification_started', uid, request);
  end if;
  perform private.relay_say(uid,
    private.relay_text('verify_intro') || E'\n\nVerification lasts 1 month per renewal.\n' || private.relay_fee_words(),
    private.relay_payment_card(request, case when open_one.status = 'needs_more' then 'more' else 'payment' end));
end $$;

create or replace function private.relay_start_paid_verification(uid uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  open_one private.relay_verifications;
  request uuid;
begin
  select v.* into open_one from private.relay_verifications v
    where v.user_id = uid and v.status in ('awaiting_payment', 'pending', 'needs_more');
  if open_one.id is not null and open_one.status = 'pending' then
    perform private.relay_say(uid, 'Your receipt is with the Relay team for review. We''ll message you here as soon as it''s checked.',
      jsonb_build_object('k', 'verification', 'stage', 'pending', 'request', open_one.id));
    return;
  end if;
  if not private.verification_open() then
    perform private.relay_say(uid, private.relay_text('not_open'), jsonb_build_object('k', 'auto'));
    return;
  end if;
  request := open_one.id;
  if request is null then
    insert into private.relay_verifications (user_id, fee, currency)
      select uid, (s.data ->> 'fee')::numeric, s.data ->> 'currency' from private.relay_settings s
      returning id into request;
    perform private.relay_log(null, 'verification_started', uid, request);
  end if;
  perform private.relay_say(uid,
    private.relay_text('verify_intro') || E'\n\nVerification lasts 1 month per renewal.\n' || private.relay_fee_words(),
    private.relay_payment_card(request, case when open_one.status = 'needs_more' then 'more' else 'payment' end));
end $$;

create or replace function private.relay_expire_verifications() returns int
language plpgsql security definer set search_path = '' as $$
declare
  r record;
  n int := 0;
begin
  for r in
    select p.id
    from public.profiles p
    where not p.official
      and p.verified_at is not null
      and p.verified_until is not null
      and p.verified_until <= now()
    for update skip locked
  loop
    perform set_config('relay.badge', 'on', true);
    update public.profiles
       set verified_at = null,
           verified_until = null,
           verification_expiry_notified_at = null
     where id = r.id;
    perform set_config('relay.badge', 'off', true);
    perform private.relay_log(null, 'verification_expired', r.id, null, '{}');
    perform private.relay_say(r.id,
      E'Your 1-month Relay Verified pass has ended.\nRenew anytime to keep your blue badge and verified perks.',
      jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('Renew verification')));
    n := n + 1;
  end loop;

  for r in
    select p.id, p.verified_until
    from public.profiles p
    where not p.official
      and p.verified_at is not null
      and p.verified_until is not null
      and p.verified_until > now()
      and p.verified_until <= now() + interval '3 days'
      and p.verification_expiry_notified_at is null
    for update skip locked
  loop
    update public.profiles set verification_expiry_notified_at = now() where id = r.id;
    perform private.relay_say(r.id,
      'Heads up! Your Relay Verified pass ends on ' ||
        to_char(r.verified_until at time zone 'UTC', 'Mon DD, YYYY') ||
        '. Renew now to keep your badge and perks uninterrupted.',
      jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('Renew verification')));
  end loop;

  return n;
end $$;

create or replace function private.relay_tick() returns void
language plpgsql security definer set search_path = '' as $$
begin
  begin perform private.relay_expire_verifications(); exception when others then raise warning 'relay expire: %', sqlerrm; end;
  begin perform private.relay_release_collect(); exception when others then raise warning 'relay releases: %', sqlerrm; end;
  begin perform private.relay_deliver_due(); exception when others then raise warning 'relay announcements: %', sqlerrm; end;
  begin perform private.relay_waiting_notices(); exception when others then raise warning 'relay waiting: %', sqlerrm; end;
end $$;

create or replace function private.relay_answer(uid uuid, words text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  q text := private.relay_words(words);
  thread private.relay_threads;
  best_id uuid;
  best_question text;
  best_answer text;
  best_score real;
  others jsonb;
  prof public.profiles;
  until_ts timestamptz;
begin
  select t.* into thread from private.relay_threads t where t.user_id = uid for update;
  if (select count(*) from private.messages m where m.conversation_id = thread.conversation_id and m.sender_id = uid
      and m.sent_at > clock_timestamp() - interval '1 minute') > 12 then
    return;
  end if;

  if thread.awaiting is not null then
    if q in ('cancel', 'stop', 'never mind', 'nevermind') then
      update private.relay_threads t set awaiting = null where t.user_id = uid;
      perform private.relay_say(uid, 'Okay, cancelled.', jsonb_build_object('k', 'auto'));
    else
      perform private.relay_open_ticket(uid, thread.awaiting, words);
    end if;
    return;
  end if;

  if q in ('help', 'menu', 'hi', 'hello', 'hey', 'start', 'namaste', 'options') then
    perform private.relay_menu(uid);
  elsif q in ('try free for 1 month', 'start 1 month free trial', 'free trial', 'claim trial') then
    select p.* into prof from public.profiles p where p.id = uid for update;
    if prof.id is not null and not prof.verification_trial_used
        and not (prof.verified_at is not null and (prof.verified_until is null or prof.verified_until > now())) then
      until_ts := now() + interval '1 month';
      perform set_config('relay.badge', 'on', true);
      update public.profiles p
         set verified_at = now(), verified_until = until_ts,
             verification_trial_used = true, verification_expiry_notified_at = null
       where p.id = uid;
      perform set_config('relay.badge', 'off', true);
      perform private.relay_log(uid, 'verification_trial_claimed', uid, null, jsonb_build_object('until', until_ts));
      perform private.relay_say(uid,
        E'Welcome to Relay Verified! \U0001F389\nYour free 1-month trial is active until ' ||
          to_char(until_ts at time zone 'UTC', 'Mon DD, YYYY') || '.',
        jsonb_build_object('k', 'verification', 'stage', 'approved'));
    else
      perform private.relay_start_paid_verification(uid);
    end if;
  elsif q in ('pay for 1 month', 'renew verification', 'renew', 'extend verification') then
    if private.relay_feature('verification') then perform private.relay_start_paid_verification(uid);
    else perform private.relay_say(uid, private.relay_text('not_open'), jsonb_build_object('k', 'auto')); end if;
  elsif q in ('get verified', 'verify', 'verification', 'verify me', 'get verification')
      or (q ~ '\m(verify|verified|verification|tick|badge)\M'
          and q ~ '\m(get|want|apply|request|start|need|become|pay|buy|how do i|how can i)\M'
          and q !~ '\m(mean|means|meaning|what is|whats|why)\M') then
    if private.relay_feature('verification') then perform private.relay_start_verification(uid);
    else perform private.relay_say(uid, private.relay_text('not_open'), jsonb_build_object('k', 'auto')); end if;
  elsif q in ('verification status', 'status', 'my status') then
    perform private.relay_status(uid);
  elsif q in ('talk to a person', 'human', 'agent', 'admin', 'person', 'talk to someone', 'support') then
    update private.relay_threads t set needs_admin = true, resolved_at = null where t.user_id = uid;
    perform private.relay_say(uid, private.relay_text('human'), jsonb_build_object('k', 'auto'));
  elsif private.relay_feature('tickets') and q in ('report a problem', 'report', 'report a bug', 'bug', 'send feedback', 'feedback') then
    update private.relay_threads t set awaiting = case when q like '%feedback%' then 'feedback'
        when q like '%bug%' then 'bug' else 'report' end
      where t.user_id = uid;
    perform private.relay_say(uid, case when q like '%feedback%'
        then 'What would you like to tell us? Send it in one message (or "cancel").'
        else 'Tell us what happened in one message: who or what, and when. (Or "cancel".)' end,
      jsonb_build_object('k', 'auto'));
  else
    if private.relay_feature('faq') then
      select s.id, s.question, s.answer, s.score into best_id, best_question, best_answer, best_score
        from private.relay_faq_search(words, 1) s;
    end if;
    if best_id is not null and best_score >= 0.45 then
      update private.relay_faq f set hits = f.hits + 1 where f.id = best_id;
      select jsonb_agg(s.question) into others from private.relay_faq_search(words, 3) s where s.id <> best_id and s.score >= 0.25;
      perform private.relay_say(uid, best_answer, jsonb_build_object('k', 'auto', 'title', best_question, 'faq', best_id,
        'chips', coalesce(others, '[]'::jsonb) || jsonb_build_array('Talk to a person')));
    else
      if private.relay_feature('faq') then
        select jsonb_agg(s.question) into others from private.relay_faq_search(words, 3) s where s.score >= 0.25;
      end if;
      update private.relay_threads t set needs_admin = true, resolved_at = null where t.user_id = uid;
      perform private.relay_say(uid, private.relay_text('unknown') ||
          case when others is not null then E'\nThese might help meanwhile:' else '' end,
        jsonb_build_object('k', 'auto', 'chips', coalesce(others, '[]'::jsonb)));
    end if;
  end if;
end $$;

create or replace function private.get_badges(ids uuid[])
returns setof public.badge_card
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if cardinality(ids) > 500 then raise exception 'too_many'; end if;
  return query
    select p.id, p.official,
           (p.verified_at is not null and (p.verified_until is null or p.verified_until > now()))
    from public.profiles p
    where p.id = any (ids)
      and (p.official or (p.verified_at is not null and (p.verified_until is null or p.verified_until > now())));
end $$;

create or replace function private.relay_info() returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  v private.relay_verifications;
  prof public.profiles;
  active boolean;
  s jsonb;
begin
  select x.* into v from private.relay_verifications x where x.user_id = uid order by x.created_at desc limit 1;
  select p.* into prof from public.profiles p where p.id = uid;
  select st.data into s from private.relay_settings st limit 1;
  active := prof.id is not null and prof.verified_at is not null
    and (prof.verified_until is null or prof.verified_until > now());
  return jsonb_build_object(
    'relay', private.relay_id(),
    'conversation', (select t.conversation_id from private.relay_threads t where t.user_id = uid),
    'verified', active,
    'verifiedAt', case when active then prof.verified_at else null end,
    'verifiedUntil', case when active then prof.verified_until else null end,
    'trialEligible', (prof.id is not null and not prof.verification_trial_used and not active),
    'trialUsed', coalesce(prof.verification_trial_used, false),
    'fee', s -> 'fee',
    'currency', coalesce(s ->> 'currency', 'NPR'),
    'admin', private.is_relay_admin(uid),
    'verificationOpen', private.verification_open(),
    'request', case when v.id is null then null else jsonb_build_object('id', v.id, 'status', v.status, 'reason', v.reason) end,
    'pinned', (select d.message_id from private.relay_deliveries d join private.relay_announcements a on a.id = d.announcement_id
               where d.user_id = uid and a.pinned and a.status = 'sent' order by a.sent_at desc limit 1),
    'prefs', coalesce((select jsonb_build_object('announcements', p.announcements, 'updates', p.updates)
                       from private.relay_prefs p where p.user_id = uid), '{"announcements":true,"updates":true}'));
end $$;

create or replace function private.claim_username(wanted text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  clean text := lower(btrim(wanted));
  cur_username text;
  cur_changed_at timestamptz;
  cooldown interval := case when private.is_verified_active(uid) then interval '3 days' else interval '15 days' end;
begin
  if clean is null or clean !~ '^[a-z0-9_]{3,20}$' then
    raise exception 'invalid_username';
  end if;

  select p.username, p.username_changed_at
    into cur_username, cur_changed_at
    from public.profiles p
    where p.id = uid
    for update;

  if cur_username is not null and cur_username = clean then
    return;
  end if;

  if cur_username is not null
     and cur_changed_at is not null
     and cur_changed_at > now() - cooldown then
    raise exception 'username_cooldown';
  end if;

  perform private.check_rate(uid, 'claim_username', 5, interval '1 day');

  update public.profiles p
    set username = clean,
        username_changed_at = case
          when cur_username is not null then now()
          else p.username_changed_at
        end,
        display_name = case when p.display_name = '' then clean else p.display_name end,
        updated_at = now()
    where p.id = uid;
exception when unique_violation then
  raise exception 'username_taken';
end $$;

create or replace function private.update_profile(new_display_name text, new_bio text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  clean text := btrim(new_display_name);
  max_bio int := case when private.is_verified_active(uid) then 300 else 160 end;
begin
  if clean is null or char_length(clean) not between 1 and 50 then raise exception 'invalid_display_name'; end if;
  if new_bio is null or char_length(new_bio) > max_bio then raise exception 'invalid_bio'; end if;
  update public.profiles set display_name = clean, bio = new_bio, updated_at = now() where id = uid;
end $$;

create or replace function private.set_status_note_v3(
  note text default ''::text,
  note_audience text default 'friends'::text,
  s_title text default null::text,
  s_artist text default null::text,
  s_artwork text default null::text,
  s_preview_url text default null::text,
  s_start_ms integer default 0
) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  clean text := btrim(coalesce(note, ''));
  aud text := case when note_audience = 'close_friends' then 'close_friends' else 'friends' end;
  clean_title text := nullif(btrim(coalesce(s_title, '')), '');
  clean_artist text := nullif(btrim(coalesce(s_artist, '')), '');
  clean_art text := nullif(btrim(coalesce(s_artwork, '')), '');
  clean_url text := nullif(btrim(coalesce(s_preview_url, '')), '');
  safe_start int := greatest(0, least(coalesce(s_start_ms, 0), 30000));
  max_note int := case when private.is_verified_active(uid) then 120 else 60 end;
  stored_text text;
begin
  if clean = '' and clean_title is null then
    perform private.set_status_note('');
    return;
  end if;
  if char_length(clean) > max_note then
    raise exception 'invalid_text';
  end if;
  if clean_title is not null and (
    char_length(clean_title) > 120
    or clean_url is null
    or left(clean_url, 8) <> 'https://'
    or (clean_art is not null and left(clean_art, 8) <> 'https://')
  ) then
    raise exception 'invalid_text';
  end if;
  stored_text := case when clean <> '' then clean else left('🎵 ' || clean_title, max_note) end;
  perform private.check_rate(uid, 'status_note', 20, interval '1 hour');
  insert into private.status_notes (
    user_id, text, audience, song_title, song_artist, song_artwork, song_preview_url, song_start_ms, expires_at, updated_at
  )
  values (
    uid, stored_text, aud, clean_title, left(coalesce(clean_artist, ''), 120), left(coalesce(clean_art, ''), 500), left(clean_url, 500), safe_start, now() + interval '24 hours', now()
  )
  on conflict (user_id) do update
    set text = excluded.text,
        audience = excluded.audience,
        song_title = excluded.song_title,
        song_artist = excluded.song_artist,
        song_artwork = excluded.song_artwork,
        song_preview_url = excluded.song_preview_url,
        song_start_ms = excluded.song_start_ms,
        expires_at = excluded.expires_at,
        updated_at = excluded.updated_at;
end $$;

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('covers', 'covers', false, 5242880, array['image/jpeg', 'image/png', 'image/webp'])
on conflict (id) do nothing;

do $$
begin
  if not exists (select 1 from pg_policies where schemaname = 'storage' and tablename = 'objects' and policyname = 'read covers') then
    execute 'create policy "read covers" on storage.objects for select to authenticated using (bucket_id = ''covers'')';
  end if;
  if not exists (select 1 from pg_policies where schemaname = 'storage' and tablename = 'objects' and policyname = 'upload own cover') then
    execute 'create policy "upload own cover" on storage.objects for insert to authenticated with check (bucket_id = ''covers'' and (storage.foldername(name))[1] = (select auth.uid())::text)';
  end if;
  if not exists (select 1 from pg_policies where schemaname = 'storage' and tablename = 'objects' and policyname = 'update own cover') then
    execute 'create policy "update own cover" on storage.objects for update to authenticated using (bucket_id = ''covers'' and (storage.foldername(name))[1] = (select auth.uid())::text)';
  end if;
end $$;

create or replace function private.set_cover(new_path text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if new_path is not null and (
      new_path !~ ('^' || uid::text || '/[A-Za-z0-9-]+\.(webp|jpg|jpeg|png)$')
      or not exists (select 1 from storage.objects o where o.bucket_id = 'covers' and o.name = new_path)) then
    raise exception 'invalid_path';
  end if;
  update public.profiles set cover_path = new_path, updated_at = now() where id = uid;
end $$;

create or replace function public.set_cover(path text) returns void
language sql security invoker set search_path = '' as $$ select private.set_cover(path) $$;

create or replace function private.get_profile_v2(target uuid)
returns table (
  id uuid,
  username text,
  display_name text,
  bio text,
  avatar_path text,
  cover_path text,
  verified_at timestamptz
)
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  return query
    select p.id, p.username, p.display_name, p.bio, p.avatar_path, p.cover_path,
           case when p.verified_at is not null and (p.verified_until is null or p.verified_until > now()) then p.verified_at else null end
    from public.profiles p
    where p.id = target and p.username is not null
      and (p.id = uid or not private.is_blocked_between(uid, p.id));
end $$;

create or replace function public.get_profile_v2(user_id uuid)
returns table (
  id uuid,
  username text,
  display_name text,
  bio text,
  avatar_path text,
  cover_path text,
  verified_at timestamptz
)
language sql stable security invoker set search_path = '' as $$ select * from private.get_profile_v2(user_id) $$;

grant execute on function public.relay_claim_trial() to authenticated;
grant execute on function private.relay_claim_trial() to authenticated;
grant execute on function public.set_cover(text) to authenticated;
grant execute on function private.set_cover(text) to authenticated;
grant execute on function public.get_profile_v2(uuid) to authenticated;
grant execute on function private.get_profile_v2(uuid) to authenticated;
grant execute on function public.relay_info() to authenticated;
grant execute on function private.relay_info() to authenticated;
grant execute on function public.get_badges(uuid[]) to authenticated;
grant execute on function private.get_badges(uuid[]) to authenticated;
grant execute on function public.claim_username(text) to authenticated;
grant execute on function private.claim_username(text) to authenticated;
grant execute on function public.update_profile(text, text) to authenticated;
grant execute on function private.update_profile(text, text) to authenticated;
grant execute on function public.set_status_note_v3(text, text, text, text, text, text, integer) to authenticated;
grant execute on function private.set_status_note_v3(text, text, text, text, text, text, integer) to authenticated;
