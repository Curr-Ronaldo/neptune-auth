-- 强制更新互斥：一个渠道只允许「当前版本(status=1)」带 force_update=1
--
-- 背景：1.0.4 设为强制更新后，上传 1.0.5 时 1.0.4 被置为已下线(status=2)，
--       但它的 force_update 仍然是 1，后台就同时挂着两个「强制」；
--       一旦回滚到 1.0.4，客户端会毫无征兆地被强制降级。
--
-- 代码侧已修：ClientReleaseService#clearForceOthers
--   · 把某版本设为强制更新  → 同渠道其它版本的强制自动取消
--   · 登记新版本时就带强制  → 同上
--   · 回滚(publish)到带强制的版本 → 同上
-- 这条 SQL 只清理历史脏数据，可重复执行。

UPDATE `client_release`
   SET `force_update` = 0
 WHERE `deleted` = 0
   AND `force_update` = 1
   AND `status` <> 1;

-- 核对：每个渠道最多一条 force_update=1（结果里 forced 应全部 <= 1）
SELECT `channel`, COUNT(*) AS forced
  FROM `client_release`
 WHERE `deleted` = 0 AND `force_update` = 1
 GROUP BY `channel`;
