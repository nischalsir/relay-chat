-- The channels I run, for the account switcher: each channel where I'm an admin and haven't left.
create function private.my_channels()
returns table (id uuid, title text, followers int)
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  return query select c.id, c.title,
      (select count(*)::int from private.conversation_members f where f.conversation_id = c.id and f.left_seq is null)
    from private.conversations c
    join private.conversation_members m on m.conversation_id = c.id and m.user_id = uid and m.admin and m.left_seq is null
    where c.type = 'channel'
    order by c.title;
end $$;

create function public.my_channels()
returns table (id uuid, title text, followers int)
language sql stable security invoker set search_path = '' as $$ select * from private.my_channels() $$;

revoke execute on function private.my_channels(), public.my_channels() from public, anon, authenticated;
grant execute on function private.my_channels(), public.my_channels() to authenticated;
