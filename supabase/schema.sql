-- 日笺 · Supabase 数据库初始化，可重复执行，保留已有快照。
-- 每个账号只有一行。客户端在 items 内维护逐条记录的修改时间和删除标记。
-- 提交返回 -1 时需重新读取、合并，再带上最新 revision 重试。
begin;

create table if not exists public.rijian_data (
  user_id uuid primary key references auth.users(id) on delete cascade,
  revision bigint not null default 1 check (revision > 0),
  items jsonb not null check (pg_catalog.jsonb_typeof(items) = 'object'),
  updated_at timestamptz not null default pg_catalog.clock_timestamp()
);

alter table public.rijian_data enable row level security;
alter table public.rijian_data force row level security;

-- 专用函数所有者只在执行提交函数时使用，保留行级策略。
do $role$
begin
  if not exists (select from pg_catalog.pg_roles where rolname = 'rijian_commit_writer') then
    create role rijian_commit_writer nologin noinherit;
  end if;
  if exists (select from pg_catalog.pg_roles where rolname = 'rijian_commit_writer'
             and (rolcanlogin or rolsuper or rolbypassrls or rolcreaterole or rolcreatedb or rolreplication or rolinherit))
     or pg_catalog.pg_has_role('authenticated', 'rijian_commit_writer', 'MEMBER')
     or pg_catalog.pg_has_role('anon', 'rijian_commit_writer', 'MEMBER') then
    raise exception 'Unsafe rijian_commit_writer role configuration';
  end if;
end;
$role$;
grant rijian_commit_writer to current_user;
grant usage on schema auth, public to rijian_commit_writer;
grant execute on function auth.uid() to rijian_commit_writer;

revoke all privileges on table public.rijian_data from public, anon, authenticated;
revoke all privileges (user_id, revision, items, updated_at) on public.rijian_data
  from public, anon, authenticated;
grant select on public.rijian_data to authenticated;
grant select (user_id, revision), insert (user_id, items), update (revision, items)
  on public.rijian_data to rijian_commit_writer;
drop policy if exists rijian_select_own on public.rijian_data;
create policy rijian_select_own on public.rijian_data
  for select to authenticated, rijian_commit_writer
  using (user_id = (select auth.uid()));

drop policy if exists rijian_insert_own on public.rijian_data;
create policy rijian_insert_own on public.rijian_data
  for insert to rijian_commit_writer
  with check (user_id = (select auth.uid()) and revision = 1);

drop policy if exists rijian_update_own on public.rijian_data;
create policy rijian_update_own on public.rijian_data
  for update to rijian_commit_writer
  using (user_id = (select auth.uid()))
  with check (user_id = (select auth.uid()));

-- 直接更新表也必须将版本号递增 1，时间戳只由数据库写入。
create or replace function public.rijian_guard_update()
returns trigger
language plpgsql
security invoker
set search_path = ''
as $guard$
begin
  if new.revision is distinct from old.revision + 1 then
    raise exception 'revision must advance by one' using errcode = '23514';
  end if;
  new.updated_at := pg_catalog.clock_timestamp();
  return new;
end;
$guard$;

revoke all privileges on function public.rijian_guard_update() from public, anon, authenticated;
drop trigger if exists rijian_on_update on public.rijian_data;
create trigger rijian_on_update before update on public.rijian_data
  for each row execute function public.rijian_guard_update();

create or replace function public.rijian_commit(expected_revision bigint, new_items jsonb)
returns bigint
language plpgsql
security definer
set search_path = ''
as $commit$
declare
  caller_id uuid := auth.uid();
  saved_revision bigint;
begin
  if caller_id is null then
    raise exception 'Sign-in required' using errcode = '42501';
  end if;
  if expected_revision is null or expected_revision < 0 then
    raise exception 'expected_revision must be nonnegative' using errcode = '22023';
  end if;
  if pg_catalog.jsonb_typeof(new_items) is distinct from 'object' then
    raise exception 'new_items must be a JSON object' using errcode = '22023';
  end if;

  if expected_revision = 0 then
    insert into public.rijian_data (user_id, items)
      values (caller_id, new_items)
      on conflict (user_id) do nothing
      returning revision into saved_revision;
  else
    -- 版本比较和写入在同一条语句完成。已有其他提交时不覆盖。
    update public.rijian_data
      set items = new_items, revision = expected_revision + 1
      where user_id = caller_id and revision = expected_revision
      returning revision into saved_revision;
  end if;
  return coalesce(saved_revision, -1::bigint);
end;
$commit$;

grant create on schema public to rijian_commit_writer;
alter function public.rijian_commit(bigint, jsonb) owner to rijian_commit_writer;
revoke create on schema public from rijian_commit_writer;

revoke all privileges on function public.rijian_commit(bigint, jsonb) from public, anon, authenticated;
grant execute on function public.rijian_commit(bigint, jsonb) to authenticated;

-- 同时检查继承权限；若项目另有授权，回滚本次迁移，避免留下其他写入入口。
do $acl$
declare
  client_role name;
begin
  foreach client_role in array array['anon', 'authenticated'] loop
    if pg_catalog.has_any_column_privilege(client_role, 'public.rijian_data', 'INSERT, UPDATE')
       or pg_catalog.has_table_privilege(client_role, 'public.rijian_data', 'DELETE, TRUNCATE, TRIGGER') then
      raise exception 'Unexpected direct write privileges for %', client_role;
    end if;
  end loop;
end;
$acl$;

notify pgrst, 'reload schema';
commit;
