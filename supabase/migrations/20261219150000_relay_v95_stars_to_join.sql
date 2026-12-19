-- Stars to join: a channel's or group's owner asks a price, paid once, into the owner's wallet. People an admin adds to
-- a paid group wait as invites until they pay.

alter table private.conversations add column join_stars int not null default 0 check (join_stars between 0 and 10000);

create table private.join_payments (
  id uuid primary key default gen_random_uuid(),
  conversation_id uuid references private.conversations (id) on delete set null,
  user_id uuid references public.profiles (id) on delete set null,
  owner_id uuid references public.profiles (id) on delete set null,
  stars int not null check (stars > 0),
  bonus_stars int not null default 0 check (bonus_stars between 0 and stars),
  created_at timestamptz not null default now(),
  refunded_at timestamptz
);
create unique index join_payments_once on private.join_payments (conversation_id, user_id) where refunded_at is null;
create index join_payments_user on private.join_payments (user_id);
create index join_payments_owner on private.join_payments (owner_id);

create table private.group_invites (
  conversation_id uuid not null references private.conversations (id) on delete cascade,
  user_id uuid not null references auth.users (id) on delete cascade,
  invited_by uuid references auth.users (id) on delete set null,
  created_at timestamptz not null default now(),
  primary key (conversation_id, user_id)
);
create index group_invites_user on private.group_invites (user_id);
create index group_invites_by on private.group_invites (invited_by);

alter table private.join_payments enable row level security;
alter table private.group_invites enable row level security;
revoke all on private.join_payments, private.group_invites from public, anon, authenticated;

alter table private.star_transactions drop constraint star_transactions_kind_check;
alter table private.star_transactions add constraint star_transactions_kind_check check (kind in (
  'topup', 'verified', 'gift_sent', 'gift_received', 'admin_grant', 'withdraw', 'withdraw_refund', 'referral_bonus',
  'join_paid', 'join_earned', 'join_refund'));

-- Who owns it, and what it costs ------------------------------------------------------------------------------------------
-- Whoever started a channel or group, while they are still in it. Null when nobody is: then joining is free.
create function private.join_owner(chat uuid) returns uuid
language sql stable security definer set search_path = '' as $$
  select c.created_by from private.conversations c
    where c.id = chat and c.type in ('channel', 'group') and c.close_story_of is null
      and private.is_active_member(c.id, c.created_by)
$$;

-- What this person has to pay now.
create function private.join_price(chat uuid, person uuid) returns int
language sql stable security definer set search_path = '' as $$
  select coalesce((select c.join_stars from private.conversations c
    where c.id = chat and c.join_stars > 0 and private.join_owner(c.id) is not null
      and not private.is_active_member(c.id, person)
      and not exists (select 1 from private.join_payments p
        where p.conversation_id = c.id and p.user_id = person and p.refunded_at is null)), 0)
$$;

create function private.set_join_stars(chat uuid, price int) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  kind text;
begin
  select c.type into kind from private.conversations c
    where c.id = chat and c.type in ('channel', 'group') and c.close_story_of is null for update;
  if not found then raise exception 'not_found'; end if;
  if private.join_owner(chat) is distinct from uid then raise exception 'not_owner'; end if;
  if price is null or price not between 0 and 10000 then raise exception 'invalid_amount'; end if;
  if private.channel_held(chat) then raise exception 'channel_deleted'; end if;
  perform private.check_rate(uid, 'set_join_stars', 30, interval '1 hour');
  update private.conversations c set join_stars = price where c.id = chat;
  if kind = 'channel' then perform private.channel_changed(chat); end if;
end $$;

create function private.get_join_settings(chat uuid) returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if not private.is_active_member(chat, uid) then raise exception 'not_found'; end if;
  return (select jsonb_build_object(
      'price', c.join_stars,
      'owner', private.join_owner(c.id) is not distinct from uid,
      'invites', case when (select m.admin from private.conversation_members m where m.conversation_id = c.id and m.user_id = uid) then
        coalesce((select jsonb_agg(jsonb_build_object('id', p.id, 'username', p.username, 'name', p.display_name, 'avatar', p.avatar_path)
            order by i.created_at, p.id)
          from private.group_invites i join public.profiles p on p.id = i.user_id where i.conversation_id = c.id), '[]'::jsonb)
        else '[]'::jsonb end)
    from private.conversations c where c.id = chat and c.type in ('channel', 'group') and c.close_story_of is null);
end $$;

-- Invites -------------------------------------------------------------------------------------------------------------------
create function private.my_group_invites()
returns table (conversation_id uuid, title text, members int, price int, invited_by text, created_at timestamptz)
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  return query select c.id, c.title,
      (select count(*)::int from private.conversation_members m where m.conversation_id = c.id and m.left_seq is null),
      private.join_price(c.id, uid), coalesce(nullif(p.display_name, ''), p.username), i.created_at
    from private.group_invites i join private.conversations c on c.id = i.conversation_id
      left join public.profiles p on p.id = i.invited_by
    where i.user_id = uid order by i.created_at desc limit 50;
end $$;

-- Mine (no person given), or anyone's for a group admin.
create function private.remove_group_invite(chat uuid, person uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if coalesce(person, uid) <> uid then
    if not private.is_active_member(chat, uid) then raise exception 'not_found'; end if;
    perform private.require_admin(chat, uid);
  end if;
  delete from private.group_invites i where i.conversation_id = chat and i.user_id = coalesce(person, uid);
end $$;

create function private.invite_to_group(chat uuid, inviter uuid, person uuid, price int) returns void
language plpgsql security definer set search_path = '' as $$
declare
  by_whom public.profiles;
  group_title text;
begin
  insert into private.group_invites (conversation_id, user_id, invited_by) values (chat, person, inviter)
    on conflict do nothing;
  if not found then return; end if;
  select p.* into by_whom from public.profiles p where p.id = inviter;
  select coalesce(nullif(c.title, ''), 'a group') into group_title from private.conversations c where c.id = chat;
  perform private.queue_alert_push(person, 'social', 'group_invite', '👥 Invited to ' || group_title,
    coalesce(nullif(by_whom.display_name, ''), '@' || coalesce(by_whom.username, 'A friend')) || ' invited you. Joining costs '
      || price || case when price = 1 then ' Star.' else ' Stars.' end,
    'home', 'group_invite:' || chat || ':' || person || ':' || extract(epoch from now())::bigint, null, by_whom.avatar_path);
end $$;

-- Moving the Stars ------------------------------------------------------------------------------------------------------------
-- From a new member to the owner. Bonus Stars go first and stay bonus Stars, as with gifts.
create function private.move_join_stars(chat uuid, payer uuid, owner uuid, price int, tx uuid) returns bigint
language plpgsql security definer set search_path = '' as $$
declare
  mine private.star_wallets;
  theirs private.star_wallets;
  bonus int;
  payment uuid;
  chat_title text;
begin
  insert into private.star_wallets (user_id) values (payer), (owner) on conflict (user_id) do nothing;
  perform 1 from private.star_wallets w where w.user_id in (payer, owner) order by w.user_id for update;
  select w.* into mine from private.star_wallets w where w.user_id = payer;
  select w.* into theirs from private.star_wallets w where w.user_id = owner;
  if mine.last_debit_at is not null and now() - mine.last_debit_at < interval '2 seconds' then raise exception 'slow_down'; end if;
  if mine.balance < price then raise exception 'insufficient_stars'; end if;
  bonus := least(mine.bonus_balance, price);
  select c.title into chat_title from private.conversations c where c.id = chat;
  insert into private.join_payments (conversation_id, user_id, owner_id, stars, bonus_stars)
    values (chat, payer, owner, price, bonus) returning id into payment;
  update private.star_wallets w set balance = w.balance - price, bonus_balance = w.bonus_balance - bonus,
      total_spent = w.total_spent + price, last_debit_at = now(), updated_at = now() where w.user_id = payer;
  update private.star_wallets w set balance = w.balance + price, bonus_balance = w.bonus_balance + bonus,
      total_earned = w.total_earned + price, updated_at = now() where w.user_id = owner;
  insert into private.star_transactions (user_id, counterparty_id, kind, delta, balance_after, note, ref_id, client_tx_id) values
    (payer, owner, 'join_paid', -price, mine.balance - price, chat_title, payment, tx),
    (owner, payer, 'join_earned', price, theirs.balance + price, chat_title, payment, null);
  return mine.balance - price;
end $$;

-- Back to someone removed within a day, from the owner.
create function private.refund_join(chat uuid, person uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  paid private.join_payments;
  mine private.star_wallets;
  theirs private.star_wallets;
  chat_title text;
begin
  -- The chat first, then the wallets, as joining does: two at once wait instead of blocking each other.
  perform 1 from private.conversations c where c.id = chat for update;
  select p.* into paid from private.join_payments p where p.conversation_id = chat and p.user_id = person
    and p.refunded_at is null and p.created_at > now() - interval '24 hours' for update;
  if not found or paid.owner_id is null then return; end if;
  perform 1 from private.star_wallets w where w.user_id in (person, paid.owner_id) order by w.user_id for update;
  select w.* into mine from private.star_wallets w where w.user_id = person;
  select w.* into theirs from private.star_wallets w where w.user_id = paid.owner_id;
  if coalesce(theirs.balance, 0) < paid.stars then raise exception 'refund_short'; end if;
  select c.title into chat_title from private.conversations c where c.id = chat;
  update private.join_payments p set refunded_at = now() where p.id = paid.id;
  update private.star_wallets w set balance = w.balance - paid.stars,
      bonus_balance = least(greatest(w.bonus_balance - paid.bonus_stars, 0), w.balance - paid.stars),
      total_earned = greatest(w.total_earned - paid.stars, 0), updated_at = now() where w.user_id = paid.owner_id;
  update private.star_wallets w set balance = w.balance + paid.stars, bonus_balance = w.bonus_balance + paid.bonus_stars,
      total_spent = greatest(w.total_spent - paid.stars, 0), updated_at = now() where w.user_id = person;
  insert into private.star_transactions (user_id, counterparty_id, kind, delta, balance_after, note, ref_id) values
    (person, paid.owner_id, 'join_refund', paid.stars, mine.balance + paid.stars, chat_title, paid.id),
    (paid.owner_id, person, 'join_refund', -paid.stars, theirs.balance - paid.stars, chat_title, paid.id);
end $$;

-- Joining ---------------------------------------------------------------------------------------------------------------------
create function private.join_with_stars(chat uuid, expected int, tx uuid) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  c private.conversations;
  invite private.group_invites;
  owner uuid;
  price int;
  left_over bigint;
  change bigint;
  actor uuid;
  me public.profiles;
begin
  if tx is null then raise exception 'invalid_input'; end if;
  -- One at a time per chat: the price, the room left and the payment can't change under us.
  select x.* into c from private.conversations x
    where x.id = chat and x.type in ('channel', 'group') and x.close_story_of is null for update;
  if not found then raise exception 'not_found'; end if;
  if private.is_active_member(chat, uid) then
    return jsonb_build_object('paid', 0, 'balance', coalesce((select w.balance from private.star_wallets w where w.user_id = uid), 0));
  end if;
  if c.type = 'group' then
    select i.* into invite from private.group_invites i where i.conversation_id = chat and i.user_id = uid;
    if not found then raise exception 'not_found'; end if;
  elsif private.channel_held(chat) then
    raise exception 'channel_deleted';
  end if;
  price := private.join_price(chat, uid);
  if price is distinct from expected then raise exception 'price_changed'; end if;
  perform private.check_rate(uid, 'join_with_stars', 30, interval '1 hour');
  if (select count(*) from private.conversation_members m where m.conversation_id = chat and m.left_seq is null)
      >= (case when c.type = 'group' then private.group_max() else private.channel_max() end) then
    raise exception '%', c.type || '_full';
  end if;
  owner := private.join_owner(chat);
  if price > 0 then
    if private.is_deactivated(owner) then raise exception 'owner_away'; end if;
    left_over := private.move_join_stars(chat, uid, owner, price, tx);
  end if;
  -- In first, then the notice: whoever left before can't announce anything until they are back.
  insert into private.conversation_members (conversation_id, user_id, accepted, admin, joined_at) values (chat, uid, true, false, now())
    on conflict (conversation_id, user_id) do update
      set left_seq = null, admin = false, removed = false, declined = false, accepted = true, joined_at = now();
  if c.type = 'group' then
    actor := case when private.is_active_member(chat, invite.invited_by) then invite.invited_by else coalesce(owner, uid) end;
    change := private.group_notice(chat, actor, jsonb_build_object('k', 'added', 'user', uid, 'name', private.name_of(uid)));
    delete from private.group_invites i where i.conversation_id = chat and i.user_id = uid;
    perform private.hint(chat, 'message', change);
  else
    perform realtime.send(jsonb_build_object('conversation_id', chat, 'change_seq', 0), 'message', 'user:' || uid, true);
  end if;
  if price > 0 then
    select p.* into me from public.profiles p where p.id = uid;
    perform private.queue_alert_push(owner, 'wallet', 'join_earned',
      coalesce(nullif(me.display_name, ''), '@' || coalesce(me.username, 'Someone')) || ' joined ' || coalesce(nullif(c.title, ''), 'your group'),
      price || case when price = 1 then ' Star' else ' Stars' end || ' added to your wallet',
      'conversation', 'join_earned:' || tx, chat, me.avatar_path);
  end if;
  return jsonb_build_object('paid', price,
    'balance', coalesce(left_over, (select w.balance from private.star_wallets w where w.user_id = uid), 0));
end $$;

-- What is already there ---------------------------------------------------------------------------------------------------------
create function pg_temp.v95_patch(fn regprocedure, old text, new text) returns void language plpgsql as $$
declare
  before text := replace(pg_get_functiondef(fn), chr(13), '');
begin
  if position(old in before) = 0 then raise exception '% did not change', fn; end if;
  execute replace(before, old, new);
end $$;

-- The old Follow button: only where joining is free.
select pg_temp.v95_patch('private.follow_channel(uuid)', '  perform private.check_rate(uid, ''follow_channel''',
  '  if private.join_price(channel, uid) > 0 then raise exception ''stars_needed''; end if;
  perform private.check_rate(uid, ''follow_channel''');
-- Adding to a paid group invites whoever hasn't paid.
select pg_temp.v95_patch('private.add_group_members(uuid, uuid[])', '    perform private.check_can_add(uid, member);
',
  '    perform private.check_can_add(uid, member);
    if private.join_price(conversation, member) > 0 then
      perform private.invite_to_group(conversation, uid, member, private.join_price(conversation, member));
      continue;
    end if;
    delete from private.group_invites i where i.conversation_id = add_group_members.conversation and i.user_id = member;
');
select pg_temp.v95_patch('private.add_group_members(uuid, uuid[])', '  perform private.hint(conversation, ''message'', change);',
  '  if change is not null then perform private.hint(conversation, ''message'', change); end if;');
select pg_temp.v95_patch('private.remove_group_member(uuid, uuid)', '  change := private.group_notice(',
  '  perform private.refund_join(conversation, member);
  change := private.group_notice(');
-- The page: the price, and no posts before joining.
select pg_temp.v95_patch('private.get_channel_page(uuid)', '''held'', private.channel_held(c.id),',
  '''held'', private.channel_held(c.id),
    ''join_stars'', c.join_stars,
    ''price'', private.join_price(c.id, uid),');
select pg_temp.v95_patch('private.get_channel_page(uuid)', 'where m.id = c.pinned_message_id and m.deleted_at is null)',
  'where m.id = c.pinned_message_id and m.deleted_at is null and private.join_price(c.id, uid) = 0)');
drop function pg_temp.v95_patch(regprocedure, text, text);

create function private.search_channels_v3(words text)
returns table (id uuid, title text, about text, followers int, following boolean, photo text, price int)
language sql stable security definer set search_path = '' as $$
  select s.id, s.title, s.about, s.followers, s.following, s.photo, private.join_price(s.id, private.require_user())
    from private.search_channels_v2(words) s
$$;

-- The deletion card also says how many people paid.
drop function public.relay_admin_channel_deletions();
drop function private.relay_admin_channel_deletions();
create function private.relay_admin_channel_deletions()
returns table (id uuid, channel_id uuid, title text, user_id uuid, username text, display_name text, avatar_path text,
  followers int, posts int, reason text, created_at timestamptz, paid int)
language plpgsql stable security definer set search_path = '' as $$
begin
  perform private.require_relay_admin_for('channels');
  return query select d.id, d.channel_id, d.title, d.requested_by, p.username, p.display_name, p.avatar_path,
      (select count(*)::int from private.conversation_members m where m.conversation_id = d.channel_id and m.left_seq is null),
      (select count(*)::int from private.messages m where m.conversation_id = d.channel_id and m.deleted_at is null),
      d.reason, d.created_at,
      (select count(*)::int from private.join_payments j where j.conversation_id = d.channel_id and j.refunded_at is null)
    from private.channel_deletions d left join public.profiles p on p.id = d.requested_by
    where d.status = 'pending' order by d.created_at limit 200;
end $$;

-- Public names --------------------------------------------------------------------------------------------------------------------
create function public.set_join_stars(conversation_id uuid, stars int) returns void
language sql security invoker set search_path = '' as $$ select private.set_join_stars($1, $2) $$;
create function public.join_with_stars(conversation_id uuid, expected int, tx_id uuid) returns jsonb
language sql security invoker set search_path = '' as $$ select private.join_with_stars($1, $2, $3) $$;
create function public.get_join_settings(conversation_id uuid) returns jsonb
language sql stable security invoker set search_path = '' as $$ select private.get_join_settings($1) $$;
create function public.my_group_invites()
returns table (conversation_id uuid, title text, members int, price int, invited_by text, created_at timestamptz)
language sql stable security invoker set search_path = '' as $$ select * from private.my_group_invites() $$;
create function public.remove_group_invite(conversation_id uuid, user_id uuid) returns void
language sql security invoker set search_path = '' as $$ select private.remove_group_invite($1, $2) $$;
create function public.search_channels_v3(words text)
returns table (id uuid, title text, about text, followers int, following boolean, photo text, price int)
language sql stable security invoker set search_path = '' as $$ select * from private.search_channels_v3($1) $$;
create function public.relay_admin_channel_deletions()
returns table (id uuid, channel_id uuid, title text, user_id uuid, username text, display_name text, avatar_path text,
  followers int, posts int, reason text, created_at timestamptz, paid int)
language sql stable security invoker set search_path = '' as $$ select * from private.relay_admin_channel_deletions() $$;

revoke execute on function
  private.join_owner(uuid), private.join_price(uuid, uuid), private.invite_to_group(uuid, uuid, uuid, int),
  private.move_join_stars(uuid, uuid, uuid, int, uuid), private.refund_join(uuid, uuid),
  private.set_join_stars(uuid, int), private.join_with_stars(uuid, int, uuid), private.get_join_settings(uuid),
  private.my_group_invites(), private.remove_group_invite(uuid, uuid), private.search_channels_v3(text), private.relay_admin_channel_deletions(),
  public.set_join_stars(uuid, int), public.join_with_stars(uuid, int, uuid), public.get_join_settings(uuid),
  public.my_group_invites(), public.remove_group_invite(uuid, uuid), public.search_channels_v3(text), public.relay_admin_channel_deletions()
from public, anon, authenticated;
grant execute on function
  private.set_join_stars(uuid, int), private.join_with_stars(uuid, int, uuid), private.get_join_settings(uuid),
  private.my_group_invites(), private.remove_group_invite(uuid, uuid), private.search_channels_v3(text), private.relay_admin_channel_deletions(),
  public.set_join_stars(uuid, int), public.join_with_stars(uuid, int, uuid), public.get_join_settings(uuid),
  public.my_group_invites(), public.remove_group_invite(uuid, uuid), public.search_channels_v3(text), public.relay_admin_channel_deletions()
to authenticated;
