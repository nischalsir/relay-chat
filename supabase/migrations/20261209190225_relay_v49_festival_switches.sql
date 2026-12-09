-- Relay v49: festival switches. A festival (Christmas, New Year, Nepali New Year, Dashain) groups packs.
-- Switching it on in Relay admin publishes its packs, sends its greeting to everyone in the Relay chat
-- (once a year: switching it off and on again does not send it twice), and sets the event app icon if
-- it has one. Switching it off hides its packs and puts the normal icon back.

create table private.relay_occasions (
  id text primary key check (id ~ '^[a-z0-9_-]{1,24}$'),
  name text not null check (char_length(name) between 1 and 40),
  greeting_title text not null check (char_length(greeting_title) between 1 and 120),
  greeting_body text not null check (char_length(greeting_body) between 1 and 1500),
  icon text check (icon in ('christmas', 'newyear', 'festival')),
  live boolean not null default false,
  greeted_at timestamptz,
  announcement_id uuid,
  position int not null default 0,
  updated_at timestamptz not null default now()
);
alter table private.relay_occasions enable row level security;

alter table private.relay_packs add column occasion text references private.relay_occasions(id) on delete set null;

create or replace function private.relay_pack_json(p private.relay_packs, admin boolean) returns jsonb
language sql stable set search_path = '' as $$
  select jsonb_build_object(
    'id', p.id, 'kind', p.kind, 'name', p.name, 'description', p.description,
    'verifiedOnly', p.verified_only, 'version', p.version, 'items', p.items, 'size', p.size_bytes,
    'updatedAt', p.updated_at, 'occasion', p.occasion
  ) || case when admin then jsonb_build_object('published', p.published) else '{}'::jsonb end
$$;

create function private.relay_occasion_json(o private.relay_occasions) returns jsonb
language sql stable set search_path = '' as $$
  select jsonb_build_object(
    'id', o.id, 'name', o.name, 'title', o.greeting_title, 'body', o.greeting_body, 'icon', o.icon,
    'live', o.live, 'greetedAt', o.greeted_at,
    'packs', (select count(*) from private.relay_packs p where p.occasion = o.id))
$$;

create function public.relay_admin_occasions() returns jsonb
language plpgsql stable security definer set search_path = '' as $$
begin
  perform private.require_relay_admin();
  return coalesce((select jsonb_agg(private.relay_occasion_json(o) order by o.position, o.id)
    from private.relay_occasions o), '[]'::jsonb);
end $$;

-- Changes the greeting text. Takes effect the next time it is sent.
create function public.relay_admin_save_occasion(occasion_id text, title text, body text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
begin
  title := btrim(coalesce(title, ''));
  body := btrim(coalesce(body, ''));
  if char_length(title) not between 1 and 120 or char_length(body) not between 1 and 1500 then
    raise exception 'invalid_input';
  end if;
  update private.relay_occasions o set greeting_title = title, greeting_body = body, updated_at = now()
    where o.id = occasion_id;
  if not found then raise exception 'not_found'; end if;
  perform private.relay_log(admin, 'occasion_saved', null, null, jsonb_build_object('occasion', occasion_id));
end $$;

-- Returns {"greeted": true} when this switch sent the greeting.
create function public.relay_admin_set_occasion(occasion_id text, live boolean) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
  o private.relay_occasions;
  greet boolean;
  a uuid;
begin
  live := coalesce(live, false);
  select x.* into o from private.relay_occasions x where x.id = occasion_id for update;
  if o.id is null then raise exception 'not_found'; end if;

  update private.relay_packs p set published = live, updated_at = now() where p.occasion = occasion_id;

  greet := live and (o.greeted_at is null or o.greeted_at < now() - interval '180 days');
  if greet then
    insert into private.relay_announcements (title, body, category, status, send_at, source, created_by)
      values (o.greeting_title, o.greeting_body, 'holiday', 'scheduled', now(), 'admin', admin)
      returning id into a;
  end if;

  if o.icon is not null then
    if live then
      update private.relay_settings s set data = s.data || jsonb_build_object('event_icon', o.icon) where true;
    else
      update private.relay_settings s set data = s.data - 'event_icon' where s.data ->> 'event_icon' = o.icon;
    end if;
  end if;

  update private.relay_occasions x
     set live = relay_admin_set_occasion.live,
         greeted_at = case when greet then now() else x.greeted_at end,
         announcement_id = coalesce(a, x.announcement_id),
         updated_at = now()
   where x.id = occasion_id;

  perform private.relay_log(admin, case when live then 'occasion_on' else 'occasion_off' end, null, null,
    jsonb_build_object('occasion', occasion_id, 'greeted', greet, 'announcement', a));
  if greet then perform private.relay_deliver_due(); end if;
  return jsonb_build_object('greeted', greet);
end $$;

revoke all on function private.relay_occasion_json(private.relay_occasions) from public, anon, authenticated;
revoke all on function public.relay_admin_occasions() from public, anon;
revoke all on function public.relay_admin_save_occasion(text, text, text) from public, anon;
revoke all on function public.relay_admin_set_occasion(text, boolean) from public, anon;
grant execute on function public.relay_admin_occasions() to authenticated;
grant execute on function public.relay_admin_save_occasion(text, text, text) to authenticated;
grant execute on function public.relay_admin_set_occasion(text, boolean) to authenticated;

insert into private.relay_occasions (id, name, greeting_title, greeting_body, icon, position) values
  ('christmas', 'Christmas', E'\U0001F384 Merry Christmas from Relay!',
   E'Wishing you and your loved ones a warm and happy Christmas.\n\nNew Christmas stickers, wallpapers and chat themes are ready for you. Open Profile → Packs to get them.',
   'christmas', 1),
  ('newyear', 'New Year', E'\U0001F386 Happy New Year from Relay!',
   E'Thank you for chatting on Relay this year. Wishing you a bright and happy New Year!\n\nNew Year stickers, wallpapers and chat themes are ready in Profile → Packs.',
   'newyear', 2),
  ('nepalinewyear', 'Nepali New Year', E'\U0001F33A नयाँ वर्षको शुभकामना! Happy Nepali New Year',
   E'Wishing you a happy, healthy and successful New Year. नयाँ वर्षको हार्दिक मंगलमय शुभकामना!\n\nNepali New Year stickers, wallpapers and chat themes are ready in Profile → Packs.',
   null, 3),
  ('dashain', 'Dashain', E'\U0001FA81 विजया दशमीको शुभकामना! Happy Dashain',
   E'May this Dashain bring you and your family happiness, good health and success. बडा दशैंको हार्दिक शुभकामना!\n\nDashain stickers, wallpapers and chat themes are ready in Profile → Packs.',
   'festival', 4);
