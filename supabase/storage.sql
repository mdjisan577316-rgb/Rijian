begin;
insert into storage.buckets(id,name,public,file_size_limit,allowed_mime_types)
values ('rijian-images','rijian-images',false,165000,array['image/jpeg']),
       ('rijian-releases','rijian-releases',true,134217728,array['application/json','application/vnd.android.package-archive'])
on conflict(id) do update set public=excluded.public,file_size_limit=excluded.file_size_limit,allowed_mime_types=excluded.allowed_mime_types;

drop policy if exists rijian_media_owner_read on storage.objects;
drop policy if exists rijian_media_owner_create on storage.objects;
create policy rijian_media_owner_read on storage.objects for select to authenticated using
(bucket_id='rijian-images' and name ~ ('^'||(select auth.uid())::text||'/photos/[a-f0-9]{64}[.]jpg$'));
create policy rijian_media_owner_create on storage.objects for insert to authenticated with check
(bucket_id='rijian-images' and name ~ ('^'||(select auth.uid())::text||'/photos/[a-f0-9]{64}[.]jpg$'));

-- Restrictive policies also constrain any pre-existing permissive policy on this table.
drop policy if exists rijian_media_read_guard on storage.objects;
create policy rijian_media_read_guard on storage.objects as restrictive for select to public using
(bucket_id<>'rijian-images' or name ~ ('^'||(select auth.uid())::text||'/photos/[a-f0-9]{64}[.]jpg$'));
drop policy if exists rijian_media_create_guard on storage.objects;
create policy rijian_media_create_guard on storage.objects as restrictive for insert to public with check
(bucket_id not in ('rijian-releases','rijian-images') or
 (bucket_id='rijian-images' and name ~ ('^'||(select auth.uid())::text||'/photos/[a-f0-9]{64}[.]jpg$')));
drop policy if exists rijian_release_update_guard on storage.objects;
create policy rijian_release_update_guard on storage.objects as restrictive for update to public using
(bucket_id not in ('rijian-images','rijian-releases')) with check (bucket_id not in ('rijian-images','rijian-releases'));
drop policy if exists rijian_release_delete_guard on storage.objects;
create policy rijian_release_delete_guard on storage.objects as restrictive for delete to public using
(bucket_id not in ('rijian-images','rijian-releases'));
drop policy if exists rijian_bucket_insert_guard on storage.buckets;
create policy rijian_bucket_insert_guard on storage.buckets as restrictive for insert to public
with check (id not in ('rijian-images','rijian-releases'));
drop policy if exists rijian_bucket_update_guard on storage.buckets;
create policy rijian_bucket_update_guard on storage.buckets as restrictive for update to public
using (id not in ('rijian-images','rijian-releases')) with check (id not in ('rijian-images','rijian-releases'));
drop policy if exists rijian_bucket_delete_guard on storage.buckets;
create policy rijian_bucket_delete_guard on storage.buckets as restrictive for delete to public
using (id not in ('rijian-images','rijian-releases'));
commit;
