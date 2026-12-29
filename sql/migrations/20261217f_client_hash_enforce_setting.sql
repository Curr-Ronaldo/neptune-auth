-- 客户端发布包哈希校验：默认关闭，待最终加壳 exe 哈希登记后由后台启用。
INSERT INTO system_setting(k,v,label)
VALUES('security_client_hash_enforce','0','客户端发布包哈希校验')
ON DUPLICATE KEY UPDATE k=VALUES(k);
