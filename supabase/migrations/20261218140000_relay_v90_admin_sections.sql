-- Admin sections. An owner chooses, per admin, which parts of Relay admin they can use; the server enforces it.
-- No list (null) means everything, so existing admins keep what they have. Owners always have everything, and
-- managing the team stays owner-only. A refused section raises not_allowed. No existing signature changes.

create function private.admin_section_keys() returns text[]
language sql immutable set search_path = '' as $$
  select array['stars', 'verification', 'inbox', 'tickets', 'channels', 'announcements', 'festivals', 'packs', 'faq', 'settings']
$$;

alter table private.relay_admins add column sections text[]
  check (sections is null or sections <@ array['stars', 'verification', 'inbox', 'tickets', 'channels', 'announcements',
    'festivals', 'packs', 'faq', 'settings']);

create function private.relay_admin_can(uid uuid, section text) returns boolean
language sql stable security definer set search_path = '' as $$
  select coalesce((select a.role = 'owner' or a.sections is null or section = any (a.sections)
    from private.relay_admins a where a.user_id = uid), false)
$$;

-- What someone can use, in the standard order; null when they aren't an admin.
create function private.relay_admin_sections_of(uid uuid) returns text[]
language sql stable security definer set search_path = '' as $$
  select array(select k from unnest(private.admin_section_keys()) with ordinality s(k, i)
      where a.role = 'owner' or a.sections is null or k = any (a.sections) order by i)
    from private.relay_admins a where a.user_id = uid
$$;

create function private.require_relay_admin_for(section text) returns uuid
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_relay_admin();
begin
  if not private.relay_admin_can(uid, section) then raise exception 'not_allowed'; end if;
  return uid;
end $$;

-- Every admin function checks its own section. -----------------------------------------------------------------
create function pg_temp.gate(fn regprocedure, section text) returns void
language plpgsql as $$
declare
  before text := pg_get_functiondef(fn);
  after text := regexp_replace(before, 'private\.require_relay_admin\((false)?\)',
    'private.require_relay_admin_for(' || quote_literal(section) || ')', 'g');
begin
  if after = before then raise exception 'gate did not apply to %', fn; end if;
  execute after;
end $$;

select pg_temp.gate(f::regprocedure, s) from (values
  ('private.admin_star_topups(text)', 'stars'),
  ('private.admin_star_withdrawals(text)', 'stars'),
  ('private.admin_decide_star_topup(uuid,text,text)', 'stars'),
  ('private.admin_decide_star_withdrawal(uuid,text,text,text)', 'stars'),
  ('private.admin_grant_stars(text,bigint,text)', 'stars'),
  ('private.relay_admin_verifications(text)', 'verification'),
  ('private.relay_admin_decide(uuid,text,text)', 'verification'),
  ('private.relay_admin_set_verified(uuid,boolean,text)', 'verification'),
  ('private.relay_admin_inbox(text)', 'inbox'),
  ('private.relay_admin_thread(uuid,bigint,integer)', 'inbox'),
  ('private.relay_admin_reply(uuid,text)', 'inbox'),
  ('private.relay_admin_thread_state(uuid,text,boolean,uuid)', 'inbox'),
  ('private.relay_admin_tickets(text)', 'tickets'),
  ('private.relay_admin_ticket_status(uuid,text)', 'tickets'),
  ('private.relay_admin_channel_requests(text)', 'channels'),
  ('private.relay_admin_decide_channel(uuid,boolean,text)', 'channels'),
  ('private.relay_admin_announcements()', 'announcements'),
  ('private.relay_admin_save_announcement(uuid,jsonb)', 'announcements'),
  ('private.relay_admin_send_announcement(uuid,timestamp with time zone)', 'announcements'),
  ('private.relay_admin_remove_announcement(uuid,boolean)', 'announcements'),
  ('public.relay_admin_occasions()', 'festivals'),
  ('public.relay_admin_plan_occasion(text,timestamp with time zone,boolean,boolean)', 'festivals'),
  ('public.relay_admin_save_occasion(text,text,text)', 'festivals'),
  ('public.relay_admin_set_event_icon(text)', 'festivals'),
  ('public.relay_admin_set_occasion(text,boolean)', 'festivals'),
  ('public.relay_admin_test_occasion(text)', 'festivals'),
  ('public.relay_admin_packs()', 'packs'),
  ('public.relay_admin_save_pack(uuid,text,text,text,boolean,jsonb)', 'packs'),
  ('public.relay_admin_publish_pack(uuid,boolean)', 'packs'),
  ('public.relay_admin_delete_pack(uuid)', 'packs'),
  ('private.relay_admin_faq()', 'faq'),
  ('private.relay_admin_save_faq(uuid,uuid,text,text,text[],boolean,integer)', 'faq'),
  ('private.relay_admin_delete_faq(uuid)', 'faq'),
  ('private.relay_admin_save_category(uuid,text,integer)', 'faq'),
  ('private.relay_admin_delete_category(uuid)', 'faq'),
  ('private.relay_admin_settings()', 'settings'),
  ('private.relay_admin_save_settings(jsonb)', 'settings'),
  ('private.relay_admin_profile(text,text)', 'settings'),
  ('private.relay_admin_ai_status()', 'settings')
) as m(f, s);

-- Home: counts only for sections the admin has (null otherwise), and which sections those are. -----------------
create or replace function private.relay_admin_overview() returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
  can_verify boolean := private.relay_admin_can(admin, 'verification');
begin
  return jsonb_build_object(
    'users', (select count(*) from auth.users u where u.id <> private.relay_id()),
    'verified', (select count(*) from public.profiles p where p.verified_at is not null),
    'pending', case when can_verify then (select count(*) from private.relay_verifications v where v.status = 'pending') end,
    'awaitingPayment', case when can_verify then
      (select count(*) from private.relay_verifications v where v.status in ('awaiting_payment', 'needs_more')) end,
    'rejected', case when can_verify then (select count(*) from private.relay_verifications v where v.status = 'rejected') end,
    'waiting', case when private.relay_admin_can(admin, 'inbox') then
      (select count(*) from private.relay_threads t where t.needs_admin) end,
    'openTickets', case when private.relay_admin_can(admin, 'tickets') then
      (select count(*) from private.relay_tickets k where k.status <> 'closed') end,
    'starRequests', case when private.relay_admin_can(admin, 'stars') then
      (select count(*) from private.star_topups t where t.status = 'pending')
      + (select count(*) from private.star_withdrawals w where w.status = 'pending') end,
    'channelRequests', case when private.relay_admin_can(admin, 'channels') then
      (select count(*) from private.channel_requests r where r.status = 'pending') end,
    'sections', to_jsonb(private.relay_admin_sections_of(admin)),
    'role', (select a.role from private.relay_admins a where a.user_id = admin),
    'announcements', case when private.relay_admin_can(admin, 'announcements') then
      coalesce((select jsonb_agg(jsonb_build_object('id', a.id, 'title', coalesce(a.title, left(a.body, 60)),
          'status', a.status, 'at', coalesce(a.sent_at, a.send_at, a.created_at)) order by a.created_at desc)
        from (select * from private.relay_announcements x where x.status <> 'deleted' order by x.created_at desc limit 5) a), '[]')
      else '[]'::jsonb end,
    'activity', coalesce((select jsonb_agg(jsonb_build_object('at', l.at, 'action', l.action,
        'by', coalesce(ap.display_name, ap.username, 'Relay'), 'who', coalesce(tp.display_name, tp.username)) order by l.at desc)
      from (select * from private.relay_audit x order by x.at desc limit 15) l
      left join public.profiles ap on ap.id = l.actor left join public.profiles tp on tp.id = l.target_user), '[]'));
end $$;

-- The team, with each person's sections (null = everything). ----------------------------------------------------
create or replace function private.relay_admin_admins() returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
begin
  return coalesce((select jsonb_agg(jsonb_build_object('user', a.user_id, 'username', p.username, 'name', p.display_name,
      'role', a.role, 'added', a.added_at,
      'sections', case when a.role = 'owner' or a.sections is null then null else to_jsonb(private.relay_admin_sections_of(a.user_id)) end)
      order by a.added_at)
    from private.relay_admins a join public.profiles p on p.id = a.user_id), '[]');
end $$;

-- Owners choose an admin's sections; null gives everything. -----------------------------------------------------
create function private.relay_admin_set_sections(name text, wanted text[]) returns void
language plpgsql security definer set search_path = '' as $$
declare
  owner uuid := private.require_relay_admin(true);
  target uuid := (select p.id from public.profiles p where p.username = lower(btrim(name)));
begin
  if target is null then raise exception 'not_found'; end if;
  if (select a.role from private.relay_admins a where a.user_id = target) is distinct from 'admin' then
    raise exception 'invalid_role';
  end if;
  if wanted is not null and (array_position(wanted, null) is not null or not wanted <@ private.admin_section_keys()) then
    raise exception 'invalid_input';
  end if;
  update private.relay_admins a set sections = case when wanted is null then null
      else array(select distinct k from unnest(wanted) k order by k) end
    where a.user_id = target;
  perform private.relay_log(owner, 'admin_sections', target, null, jsonb_build_object('sections', wanted));
end $$;

create function public.relay_admin_set_sections(username text, sections text[]) returns void
language sql security invoker set search_path = '' as $$ select private.relay_admin_set_sections($1, $2) $$;

revoke execute on function
  private.admin_section_keys(), private.relay_admin_can(uuid, text), private.relay_admin_sections_of(uuid),
  private.require_relay_admin_for(text), private.relay_admin_set_sections(text, text[]),
  public.relay_admin_set_sections(text, text[])
from public, anon, authenticated;
grant execute on function
  private.relay_admin_set_sections(text, text[]), public.relay_admin_set_sections(text, text[])
to authenticated;
