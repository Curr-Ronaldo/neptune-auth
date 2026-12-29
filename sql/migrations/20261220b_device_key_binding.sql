-- R9 设备密钥绑定：会话表记录登录时绑定的设备 Ed25519 公钥（base64，32 字节裸公钥）。
ALTER TABLE client_session
    ADD COLUMN device_pubkey varchar(128) DEFAULT NULL COMMENT '设备 Ed25519 公钥(base64)' AFTER hwid;
