-- 2026-12-16 内核 _EPROCESS 布局表（按 ntkrnlmp.pdb 的 GUID+Age 索引）
-- 数据由后端启动时从 classpath:kernel_layouts.json 自动导入（表为空才导入）；
-- 之后以服务器数据库为准，通过 /api/v1/admin/kernel-layouts 维护。
-- create_time 是 _EPROCESS.CreateTime 偏移，不是时间戳。
CREATE TABLE IF NOT EXISTS kernel_layout (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  guid CHAR(32) NOT NULL,
  image_age INT NOT NULL,
  pdb_name VARCHAR(32) NOT NULL DEFAULT 'ntkrnlmp.pdb',
  eprocess_size INT NOT NULL,
  pid INT NOT NULL,
  vm INT NOT NULL,
  section_base INT NOT NULL,
  create_time INT NOT NULL,
  full_size INT NOT NULL DEFAULT 0,
  instance INT NOT NULL DEFAULT 0,
  instance_size INT NOT NULL DEFAULT 0,
  working_set INT NOT NULL,
  working_set_width INT NOT NULL DEFAULT 0,
  support_kind VARCHAR(16) NOT NULL DEFAULT 'full',
  enabled TINYINT NOT NULL DEFAULT 1,
  created_at DATETIME(6) NOT NULL,
  updated_at DATETIME(6) NOT NULL,
  UNIQUE KEY uk_kernel_layout_guid_age (guid, image_age)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
