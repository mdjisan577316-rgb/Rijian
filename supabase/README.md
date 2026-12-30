# 可选云同步（独立项目）

本机功能无需云数据库。此目录的两份 SQL 来自日笺较早的自有工程，其中表、RPC 的参数与当前 1.7.1 客户端调用、私有图片路径在静态审查中相符；没有在当前 Supabase 上实测。它们是新建空测试项目的候选脚本，不是让已有数据库直接执行的迁移。

- schema.sql: public.rijian_data 每用户一行；revision 乐观锁；items JSONB；拒绝客户端直写；rijian_commit(expected_revision, new_items) 通过 auth.uid() 确认归属。
- storage.sql: 旧脚本配置私有 rijian-images 与空的 public rijian-releases 桶，并对写入和删除加约束。社区构建无需 release bucket；保留脚本供审查，不应将任何 APK 或个人数据自动上传。需要简化 bucket 时先验证策略安全性。
- 仅在自己的专用、空白、非生产测试项目中了解并审查脚本，必要时使用 SQL Editor 执行；不要复制任何别人的生产 URL 或 Key。
- 在 App 的账号设置输入自己的项目根地址与 publishable/anon 公钥，用自己的测试账号登录。禁止使用 service_role 或管理密钥。
- 至少用两个测试账号验证：A 看不到 B 的表行和图片；匿名请求被拒绝；版本冲突不覆盖数据；注销/切换账号不会混用数据；图片完整性符合 hash。

云管理员理论上能访问数据库；当前版本未证明端到端加密。不上传真实日记和财务记录做首次验证。
