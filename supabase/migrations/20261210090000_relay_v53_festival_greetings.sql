-- relay_v53: festival greetings that go out by themselves, with each person's name.
--
-- A festival has a day (next_at). When it comes, relay_tick sends its greeting to everyone in their Relay chat,
-- puts its packs up if it was off, and shows its app icon for three days. "{name}" in a greeting or any
-- announcement becomes the reader's first name. Yearly festivals (Christmas, New Year) move on a year by
-- themselves; festivals that follow the moon get next year's day from the admin panel.

alter table private.relay_occasions
  add column if not exists next_at timestamptz,
  add column if not exists yearly boolean not null default false,
  add column if not exists auto boolean not null default true,
  add column if not exists greeted_for timestamptz,
  add column if not exists icon_until timestamptz;

-- The first word of someone's name, or their username, for "{name}".
create or replace function private.relay_first_name(uid uuid) returns text
language sql stable security definer set search_path = '' as $$
  select coalesce(nullif(split_part(btrim(p.display_name), ' ', 1), ''), nullif(p.username, ''))
  from public.profiles p where p.id = uid
$$;

create or replace function private.relay_personal(t text, uid uuid) returns text
language sql stable security definer set search_path = '' as $$
  select case when t is null or position('{name}' in t) = 0 then t
    else replace(t, '{name}', coalesce(private.relay_first_name(uid), 'friend')) end
$$;

create or replace function private.relay_personal_payload(p jsonb, uid uuid) returns jsonb
language sql stable security definer set search_path = '' as $$
  select case when p is null then null
    else p || jsonb_strip_nulls(jsonb_build_object(
      'title', private.relay_personal(p ->> 'title', uid),
      'body', private.relay_personal(p ->> 'body', uid))) end
$$;

-- As before, with each message made out to the person it goes to.
create or replace function private.relay_deliver_due(batch integer default 500) returns integer
language plpgsql security definer set search_path = '' as $$
declare
  a private.relay_announcements;
  target uuid;
  msg uuid;
  n int := 0;
begin
  for a in select x.* from private.relay_announcements x
      where x.status in ('scheduled', 'sending') and coalesce(x.send_at, now()) <= now()
      order by x.send_at nulls first for update skip locked loop
    update private.relay_announcements x set status = 'sending' where x.id = a.id;
    for target in select t from private.relay_audience(a) t
        where not exists (select 1 from private.relay_deliveries d where d.announcement_id = a.id and d.user_id = t)
        limit batch - n loop
      msg := private.relay_say(target,
        private.relay_personal(private.relay_announcement_words(a), target),
        private.relay_personal_payload(private.relay_announcement_payload(a), target));
      insert into private.relay_deliveries (announcement_id, user_id, message_id) values (a.id, target, msg);
      n := n + 1;
    end loop;
    if not exists (select 1 from private.relay_audience(a) t
        where not exists (select 1 from private.relay_deliveries d where d.announcement_id = a.id and d.user_id = t)) then
      update private.relay_announcements x set status = 'sent', sent_at = now() where x.id = a.id;
    end if;
    exit when n >= batch;
  end loop;
  return n;
end $$;

-- As before; an edit to a sent announcement keeps each copy made out to its reader.
create or replace function private.relay_admin_save_announcement(announcement uuid, fields jsonb) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
  a private.relay_announcements;
  d record;
  change bigint;
begin
  perform private.relay_check_announcement(fields);
  if announcement is null then
    if nullif(btrim(coalesce(fields ->> 'body', '')), '') is null then raise exception 'invalid_text'; end if;
    insert into private.relay_announcements (title, body, category, image_path, video_path, link, audience, pinned, created_by)
      values (nullif(btrim(fields ->> 'title'), ''), btrim(fields ->> 'body'), coalesce(fields ->> 'category', 'general'),
        fields ->> 'image', fields ->> 'video', nullif(btrim(fields ->> 'link'), ''),
        coalesce(fields -> 'audience', '{"kind":"all"}'), coalesce((fields ->> 'pinned')::boolean, false), admin)
      returning * into a;
    perform private.relay_log(admin, 'announcement_created', null, null, jsonb_build_object('announcement', a.id));
    return a.id;
  end if;
  update private.relay_announcements x set
      title = case when fields ? 'title' then nullif(btrim(fields ->> 'title'), '') else x.title end,
      body = coalesce(btrim(fields ->> 'body'), x.body),
      category = coalesce(fields ->> 'category', x.category),
      image_path = case when fields ? 'image' then fields ->> 'image' else x.image_path end,
      video_path = case when fields ? 'video' then fields ->> 'video' else x.video_path end,
      link = case when fields ? 'link' then nullif(btrim(fields ->> 'link'), '') else x.link end,
      audience = case when x.status = 'draft' or x.status = 'scheduled' then coalesce(fields -> 'audience', x.audience) else x.audience end,
      pinned = coalesce((fields ->> 'pinned')::boolean, x.pinned),
      updated_at = now()
    where x.id = announcement and x.status <> 'deleted'
    returning * into a;
  if a.id is null then raise exception 'not_found'; end if;
  for d in select dl.message_id, dl.user_id, m.conversation_id from private.relay_deliveries dl
      join private.messages m on m.id = dl.message_id
      where dl.announcement_id = a.id and m.deleted_at is null loop
    change := private.next_change(d.conversation_id);
    update private.messages m set
        text = private.relay_personal(private.relay_announcement_words(a), d.user_id),
        media = private.relay_personal_payload(private.relay_announcement_payload(a), d.user_id),
        edited_at = clock_timestamp(), change_seq = change
      where m.id = d.message_id;
    perform private.hint(d.conversation_id, 'message', change);
  end loop;
  perform private.relay_log(admin, 'announcement_edited', null, null, jsonb_build_object('announcement', a.id));
  return a.id;
end $$;

-- Greets everyone on a festival's day, and puts the app icon back three days later.
create or replace function private.relay_occasions_tick() returns void
language plpgsql security definer set search_path = '' as $$
declare
  o private.relay_occasions;
  a uuid;
begin
  for o in select x.* from private.relay_occasions x
      where x.auto and x.next_at is not null and x.next_at <= now() and x.greeted_for is distinct from x.next_at
      for update skip locked loop
    if o.next_at > now() - interval '1 day' then
      insert into private.relay_announcements (title, body, category, status, send_at, source, created_by)
        values (o.greeting_title, o.greeting_body, 'holiday', 'scheduled', now(), 'admin', null)
        returning id into a;
      if not o.live then
        update private.relay_packs p set published = true, updated_at = now() where p.occasion = o.id;
      end if;
      if o.icon is not null then
        update private.relay_settings s set data = s.data || jsonb_build_object('event_icon', o.icon) where true;
      end if;
      update private.relay_occasions x set
          live = true, greeted_at = now(), greeted_for = o.next_at, announcement_id = a,
          icon_until = case when o.icon is not null then now() + interval '3 days' else null end,
          next_at = case when x.yearly then o.next_at + interval '1 year' else x.next_at end,
          updated_at = now()
        where x.id = o.id;
      perform private.relay_log(null, 'occasion_greeted', null, null, jsonb_build_object('occasion', o.id, 'announcement', a));
    else
      -- Missed by more than a day (the job was down): a late "happy Christmas" helps nobody.
      update private.relay_occasions x set greeted_for = o.next_at,
          next_at = case when x.yearly then o.next_at + interval '1 year' else x.next_at end, updated_at = now()
        where x.id = o.id;
    end if;
  end loop;

  -- The festival's packs stay up: hiding them would take stickers off phones. Only the icon goes back.
  for o in select x.* from private.relay_occasions x where x.icon_until is not null and x.icon_until <= now()
      for update skip locked loop
    update private.relay_settings s set data = s.data - 'event_icon' where s.data ->> 'event_icon' = o.icon;
    update private.relay_occasions x set icon_until = null, updated_at = now() where x.id = o.id;
  end loop;
end $$;

create or replace function private.relay_tick() returns void
language plpgsql security definer set search_path = '' as $$
begin
  begin perform private.relay_expire_verifications(); exception when others then raise warning 'relay expire: %', sqlerrm; end;
  begin perform private.relay_release_collect(); exception when others then raise warning 'relay releases: %', sqlerrm; end;
  begin perform private.relay_occasions_tick(); exception when others then raise warning 'relay festivals: %', sqlerrm; end;
  begin perform private.relay_deliver_due(); exception when others then raise warning 'relay announcements: %', sqlerrm; end;
  begin perform private.relay_waiting_notices(); exception when others then raise warning 'relay waiting: %', sqlerrm; end;
end $$;

create or replace function private.relay_occasion_json(o private.relay_occasions) returns jsonb
language sql stable set search_path = '' as $$
  select jsonb_build_object(
    'id', o.id, 'name', o.name, 'title', o.greeting_title, 'body', o.greeting_body, 'icon', o.icon,
    'live', o.live, 'greetedAt', o.greeted_at,
    'nextAt', o.next_at, 'yearly', o.yearly, 'auto', o.auto,
    'packs', (select count(*) from private.relay_packs p where p.occasion = o.id))
$$;

-- Sets a festival's day (null for none), whether it comes back on the same date every year, and whether it greets by itself.
create or replace function public.relay_admin_plan_occasion(occasion_id text, next_at timestamptz, yearly boolean, auto boolean)
returns void language plpgsql security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
begin
  update private.relay_occasions o set
      next_at = relay_admin_plan_occasion.next_at,
      yearly = coalesce(relay_admin_plan_occasion.yearly, o.yearly),
      auto = coalesce(relay_admin_plan_occasion.auto, o.auto),
      updated_at = now()
    where o.id = occasion_id;
  if not found then raise exception 'not_found'; end if;
  perform private.relay_log(admin, 'occasion_planned', null, null,
    jsonb_build_object('occasion', occasion_id, 'at', next_at, 'yearly', yearly, 'auto', auto));
end $$;

-- Sends the greeting to the admin alone, to see how it reads.
create or replace function public.relay_admin_test_occasion(occasion_id text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
  o private.relay_occasions;
begin
  select x.* into o from private.relay_occasions x where x.id = occasion_id;
  if o.id is null then raise exception 'not_found'; end if;
  insert into private.relay_announcements (title, body, category, audience, status, send_at, source, created_by)
    values (o.greeting_title, o.greeting_body, 'holiday', jsonb_build_object('kind', 'users', 'users', jsonb_build_array(admin)),
      'scheduled', now(), 'admin', admin);
  perform private.relay_deliver_due();
end $$;

revoke all on function private.relay_first_name(uuid) from public, anon, authenticated;
revoke all on function private.relay_personal(text, uuid) from public, anon, authenticated;
revoke all on function private.relay_personal_payload(jsonb, uuid) from public, anon, authenticated;
revoke all on function private.relay_occasions_tick() from public, anon, authenticated;
revoke all on function public.relay_admin_plan_occasion(text, timestamptz, boolean, boolean) from public, anon;
revoke all on function public.relay_admin_test_occasion(text) from public, anon;
grant execute on function public.relay_admin_plan_occasion(text, timestamptz, boolean, boolean) to authenticated;
grant execute on function public.relay_admin_test_occasion(text) to authenticated;

-- The festivals, in calendar order, greeting by name. Times are Nepal time (+05:45): 7 in the morning,
-- midnight for the New Year. Days come from the 2083 BS holiday list; the rest wait for the 2084 calendar.
insert into private.relay_occasions (id, name, greeting_title, greeting_body, icon, position, next_at, yearly) values
  ('christmas', 'Christmas', E'\U0001F384 Merry Christmas, {name}!',
   E'Wishing you and your loved ones a warm and happy Christmas, full of joy and good company.\n\nChristmas stickers, wallpapers and chat themes are in Profile → Packs.',
   'christmas', 1, '2026-12-25 07:00+05:45', true),
  ('tamulhosar', 'Tamu Lhosar', E'\U0001F389 Happy Tamu Lhosar, {name}!',
   E'तमु ल्होसारको हार्दिक शुभकामना! Wishing you and your family a new year full of good health, happiness and success.',
   null, 2, '2026-12-30 07:00+05:45', false),
  ('newyear', 'New Year', E'\U0001F386 Happy New Year, {name}!',
   E'Thank you for chatting on Relay. Wishing you a bright, healthy and happy year ahead!\n\nNew Year stickers, wallpapers and chat themes are in Profile → Packs.',
   'newyear', 3, '2027-01-01 00:00+05:45', true),
  ('maghesankranti', 'Maghe Sankranti', E'\U0001F31E Happy Maghe Sankranti, {name}!',
   E'माघे संक्रान्तिको हार्दिक शुभकामना! Enjoy the til ko laddu, chaku and ghee with your family, and stay warm.',
   null, 4, '2027-01-15 07:00+05:45', false),
  ('sonamlhosar', 'Sonam Lhosar', E'\U0001F389 Happy Sonam Lhosar, {name}!',
   E'सोनाम ल्होछारको हार्दिक शुभकामना! May the new year bring you peace, happiness and success.',
   null, 5, '2027-02-07 07:00+05:45', false),
  ('shivaratri', 'Maha Shivaratri', E'\U0001F531 Happy Maha Shivaratri, {name}!',
   E'महाशिवरात्रिको हार्दिक शुभकामना! May Lord Shiva bless you and your family with peace, strength and happiness.',
   null, 6, '2027-03-06 07:00+05:45', false),
  ('gyalpolhosar', 'Gyalpo Lhosar', E'\U0001F389 Happy Gyalpo Lhosar, {name}!',
   E'ग्याल्पो ल्होसारको हार्दिक शुभकामना! Wishing you a joyful new year with your loved ones.',
   null, 7, '2027-03-09 07:00+05:45', false),
  ('holi', 'Holi', E'\U0001F3A8 Happy Holi, {name}!',
   E'फागु पूर्णिमाको हार्दिक शुभकामना! May your days be as bright and colourful as Holi itself.',
   null, 8, '2027-03-21 07:00+05:45', false),
  ('nepalinewyear', 'Nepali New Year', E'\U0001F33A नयाँ वर्षको शुभकामना, {name}!',
   E'Wishing you a happy, healthy and successful New Year. नयाँ वर्षको हार्दिक मंगलमय शुभकामना!\n\nNepali New Year stickers, wallpapers and chat themes are in Profile → Packs.',
   null, 9, '2027-04-14 07:00+05:45', false),
  ('buddhajayanti', 'Buddha Jayanti', E'☸️ Happy Buddha Jayanti, {name}!',
   E'बुद्ध जयन्तीको हार्दिक शुभकामना! May the Buddha''s teachings bring peace and kindness to you and your family.',
   null, 10, null, false),
  ('janaipurnima', 'Janai Purnima', E'\U0001F9F5 Happy Janai Purnima, {name}!',
   E'जनै पूर्णिमा तथा रक्षाबन्धनको हार्दिक शुभकामना! Wishing you protection, good health and happiness.',
   null, 11, null, false),
  ('janmashtami', 'Krishna Janmashtami', E'\U0001FA88 Happy Krishna Janmashtami, {name}!',
   E'श्रीकृष्ण जन्माष्टमीको हार्दिक शुभकामना! May Lord Krishna fill your life with love and joy.',
   null, 12, null, false),
  ('teej', 'Teej', E'\U0001F338 Happy Teej, {name}!',
   E'हरितालिका तीजको हार्दिक शुभकामना! Wishing you a joyful Teej full of songs, dance and happiness.',
   null, 13, null, false),
  ('dashain', 'Dashain', E'\U0001FA81 विजया दशमीको शुभकामना, {name}!',
   E'May this Dashain bring you and your family happiness, good health and success. बडा दशैंको हार्दिक शुभकामना!\n\nDashain stickers, wallpapers and chat themes are in Profile → Packs.',
   'festival', 14, null, false),
  ('tihar', 'Tihar', E'\U0001FA94 Happy Tihar, {name}!',
   E'शुभ दीपावली! May the lights of Tihar fill your home with happiness, health and good fortune.',
   'festival', 15, null, false),
  ('nepalsambat', 'Nepal Sambat', E'\U0001F38A Happy Nepal Sambat, {name}!',
   E'नेपाल संवत् नयाँ वर्षको हार्दिक शुभकामना! Wishing you a bright new year.',
   null, 16, null, false),
  ('chhath', 'Chhath', E'\U0001F305 Happy Chhath, {name}!',
   E'छठ पर्वको हार्दिक शुभकामना! May Chhathi Maiya bless you and your family with health and happiness.',
   null, 17, null, false)
on conflict (id) do update set
  greeting_title = excluded.greeting_title, greeting_body = excluded.greeting_body, position = excluded.position,
  next_at = coalesce(private.relay_occasions.next_at, excluded.next_at),
  yearly = excluded.yearly, updated_at = now();
