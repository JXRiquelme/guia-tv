-- TVOD: vincular un Roku con la cuenta de Google (pegar una vez en Supabase > SQL Editor > Run).
-- El Roku muestra un código; el teléfono lo confirma; desde ahí el Roku lee (solo lectura) los canales,
-- el servidor y la guía de esa cuenta usando una clave larga que nunca sale del Roku.

create table if not exists public.roku_links (
  code text primary key,
  key text not null unique,
  user_id uuid references auth.users on delete cascade,
  created_at timestamptz not null default now()
);
alter table public.roku_links enable row level security;
-- sin políticas: nadie lee ni escribe la tabla directo, solo las funciones de abajo

create or replace function public.roku_request(p_code text, p_key text) returns void
language sql security definer set search_path = public as $$
  delete from roku_links where user_id is null and created_at < now() - interval '30 minutes';
  insert into roku_links(code, key) values (upper(p_code), p_key)
  on conflict (code) do nothing;
$$;

create or replace function public.roku_confirm(p_code text) returns boolean
language plpgsql security definer set search_path = public as $$
declare n int;
begin
  if auth.uid() is null then return false; end if;
  update roku_links set user_id = auth.uid()
   where code = upper(replace(p_code, '-', '')) and user_id is null
     and created_at > now() - interval '15 minutes';
  get diagnostics n = row_count;
  return n > 0;
end $$;

create or replace function public.roku_data(p_key text) returns jsonb
language sql security definer set search_path = public as $$
  select jsonb_build_object('favorites', d.favorites, 'xtream', d.xtream, 'guide', d.guide, 'history', d.history)
  from roku_links l left join user_data d on d.user_id = l.user_id
  where l.key = p_key and l.user_id is not null
  limit 1
$$;

-- "Continuar viendo" desde el Roku: junta sus avances con los de la cuenta (gana el más reciente por título)
create or replace function public.roku_save_history(p_key text, p_entries jsonb) returns boolean
language plpgsql security definer set search_path = public as $$
declare uid uuid; cur jsonb; merged jsonb;
begin
  select user_id into uid from roku_links where key = p_key and user_id is not null limit 1;
  if uid is null then return false; end if;
  select coalesce(history, '[]'::jsonb) into cur from user_data where user_id = uid;
  if not found then return false; end if;
  with todos as (
    select e from jsonb_array_elements(cur) e
    union all
    select e from jsonb_array_elements(coalesce(p_entries, '[]'::jsonb)) e
  ), con_clave as (
    select e,
           (case when coalesce(e->>'episode', 'false') = 'true' then 'e:' else 'm:' end) || coalesce(e->>'id', '') as k,
           coalesce((e->>'updated')::numeric, 0) as u
    from todos
  ), mejor as (
    select distinct on (k) e, u from con_clave order by k, u desc
  )
  select coalesce(jsonb_agg(e order by u desc), '[]'::jsonb) into merged
  from (select e, u from mejor order by u desc limit 60) x;
  update user_data set history = merged, updated_at = now() where user_id = uid;
  return true;
end $$;
revoke all on function public.roku_save_history(text, jsonb) from public;
grant execute on function public.roku_save_history(text, jsonb) to anon, authenticated;

revoke all on function public.roku_request(text, text) from public;
revoke all on function public.roku_confirm(text) from public;
revoke all on function public.roku_data(text) from public;
grant execute on function public.roku_request(text, text) to anon, authenticated;
grant execute on function public.roku_confirm(text) to authenticated;
grant execute on function public.roku_data(text) to anon, authenticated;
