-- Relay AI replies can carry step-by-step screenshots: up to 8 {image, caption} pairs, pictures only from
-- relay-files/guides/. The app shows them under the reply; older apps ignore them.
drop function public.relay_ai_reply(uuid, text, jsonb, text, boolean);

create function public.relay_ai_reply(p_user_id uuid, p_text text, p_chips jsonb default '[]'::jsonb,
  p_interaction_id text default null, p_needs_admin boolean default false, p_steps jsonb default '[]'::jsonb)
returns uuid language plpgsql security definer set search_path = '' as $$
declare
  clean_text text := btrim(coalesce(p_text, ''));
  steps jsonb;
  msg_id uuid;
begin
  if coalesce(auth.role(), '') <> 'service_role' then
    raise exception 'forbidden';
  end if;
  if clean_text = '' then
    raise exception 'empty_reply';
  end if;

  select coalesce(jsonb_agg(jsonb_build_object('image', s.image, 'caption', s.caption) order by s.n), '[]'::jsonb)
    into steps
  from (
    select e ->> 'image' as image, left(coalesce(e ->> 'caption', ''), 120) as caption, n
    from jsonb_array_elements(case when jsonb_typeof(p_steps) = 'array' then p_steps else '[]'::jsonb end)
      with ordinality as x(e, n)
    where e ->> 'image' ~ '^guides/[a-z0-9-]+/[0-9]+\.(png|webp|jpg)$'
    order by n
    limit 8
  ) s;

  if p_interaction_id is not null or p_needs_admin then
    update private.relay_threads t
       set ai_interaction_id = coalesce(p_interaction_id, t.ai_interaction_id),
           ai_interaction_at = case when p_interaction_id is not null then now() else t.ai_interaction_at end,
           needs_admin = case when p_needs_admin then true else t.needs_admin end
     where t.user_id = p_user_id;
  end if;

  msg_id := private.relay_say(
    p_user_id,
    clean_text,
    jsonb_build_object('k', 'ai', 'chips', coalesce(p_chips, '[]'::jsonb), 'steps', steps)
  );
  return msg_id;
end $$;

revoke all on function public.relay_ai_reply(uuid, text, jsonb, text, boolean, jsonb) from public, anon, authenticated;
grant execute on function public.relay_ai_reply(uuid, text, jsonb, text, boolean, jsonb) to service_role;
