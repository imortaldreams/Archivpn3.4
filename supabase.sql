-- Exécuter dans Supabase > SQL Editor. Remplacez admin@exemple.com par l'email du compte admin (Auth > Users).
create table if not exists servers (
  id text primary key, name text not null, enabled boolean not null default true,
  config text not null,               -- config .archivpn chiffrée (jamais de paramètres en clair)
  target_instance text                -- null = tous les appareils, sinon AppInstanceID précis
);
create table if not exists app_state (
  id int primary key, maintenance boolean default false, message text default '', disabled_protocols text default ''
);
insert into app_state(id) values (1) on conflict do nothing;

alter table servers enable row level security;
alter table app_state enable row level security;

create policy "lecture serveurs actifs" on servers for select using (enabled = true or (auth.jwt() ->> 'email') = 'admin@exemple.com');
create policy "admin ecrit serveurs" on servers for all using ((auth.jwt() ->> 'email') = 'admin@exemple.com') with check ((auth.jwt() ->> 'email') = 'admin@exemple.com');
create policy "lecture etat" on app_state for select using (true);
create policy "admin ecrit etat" on app_state for all using ((auth.jwt() ->> 'email') = 'admin@exemple.com') with check ((auth.jwt() ->> 'email') = 'admin@exemple.com');
