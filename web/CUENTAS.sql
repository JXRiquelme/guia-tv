-- TVOD: cuentas preparadas por el administrador.
-- Cada fila asocia un correo de Google con los datos del servidor Xtream.
-- Al iniciar sesión con ese correo (app o web), los datos se cargan solos.
-- Pegar completo en Supabase > SQL Editor > Run. Se puede ejecutar más de una vez.

create table if not exists public.accounts (
  email      text primary key check (email = lower(email)),
  xtream     jsonb not null,
  note       text default '',
  created_at timestamptz not null default now()
);

alter table public.accounts enable row level security;

-- Gmail ignora puntos y mayúsculas: jordan.riquelmeusa@ y jordanriquelmeusa@ son el mismo correo.
create or replace function public.norm_email(e text) returns text
language sql immutable as $$
  select case
    when split_part(lower(trim(e)), '@', 2) in ('gmail.com', 'googlemail.com')
      then replace(split_part(split_part(lower(trim(e)), '@', 1), '+', 1), '.', '') || '@gmail.com'
    else lower(trim(e))
  end
$$;

-- correos ya guardados con puntos quedan en su forma normal
update public.accounts set email = public.norm_email(email) where email <> public.norm_email(email);

drop policy if exists "admin todo" on public.accounts;
create policy "admin todo" on public.accounts
  for all to authenticated
  using (public.norm_email(auth.jwt() ->> 'email') = 'jordanriquelmeusa@gmail.com')
  with check (public.norm_email(auth.jwt() ->> 'email') = 'jordanriquelmeusa@gmail.com');

drop policy if exists "cada uno ve la suya" on public.accounts;
create policy "cada uno ve la suya" on public.accounts
  for select to authenticated
  using (email = public.norm_email(auth.jwt() ->> 'email'));

grant select, insert, update, delete on public.accounts to authenticated;

-- Para que Supabase no pause el proyecto por inactividad (lo llama un trabajo de GitHub cada 2 días).
create or replace function public.keepalive() returns text
language sql stable security definer set search_path = public
as $$ select case when exists (select 1 from public.user_data limit 1) then 'ok' else 'ok.' end $$;
grant execute on function public.keepalive() to anon, authenticated;

-- "Borrar mis datos de la nube" (Configuración → Cuenta de Google): cada persona borra lo suyo y su cuenta.
create or replace function public.delete_my_data() returns boolean
language plpgsql security definer set search_path = public, auth as $$
declare me uuid := auth.uid();
begin
  if me is null then return false; end if;
  delete from public.user_data where user_id = me;
  delete from public.roku_links where user_id = me;
  delete from auth.users where id = me;
  return true;
end $$;
revoke all on function public.delete_my_data() from public;
grant execute on function public.delete_my_data() to authenticated;
