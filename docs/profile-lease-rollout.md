# Profile 租约发布核对清单

本批改动目前仅在本地源码中。服务端完成配置并与对应客户端构建产物联调之前，先不要发布会请求租约的新客户端。

## 1. 核对游戏镜像与服务端配置

当前 2612.1.2.7 版本的 `PUBG SDK/PE镜像/2612.1.2.7_TslGame.exe.dump.exe` PE 文件头记录的时间戳为 `0x6B1FC8C3`，镜像大小（SizeOfImage）为 `0x1DC47000`；当前 SDK 的 `SDK/PUBG SDK _2612.1.2.7/offsets.h` 第 29 行记录 `UWorld=0x15E70B58`。发布前应再次与实际使用的游戏镜像核对。

这三项现在保存在数据库 `system_setting` 中，由管理端页面直接配置：登录管理后台 →「配置」→「安全配置」→ 找到「Profile 租约-游戏镜像时间戳」「Profile 租约-游戏镜像大小」「Profile 租约-UWorld 偏移」。当前版本初始值为：

```text
0x6B1FC8C3
0x1DC47000
0x15E70B58
```

支持十进制或 `0x` 十六进制。服务端每次请求动态读取，保存后无需重启；校验范围为 1-4294967295，且 UWorld 必须小于镜像大小。数据库键名为 `profile_lease_image_timestamp`、`profile_lease_image_size`、`profile_lease_u_world`。请求租约时若配置缺失、无效或签名不可用，服务端返回 HTTP 503；旧客户端不请求租约。还须保持服务端 Ed25519 响应签名密钥与客户端内置验签公钥匹配。

## 2. 协议与兼容性

新客户端在登录及心跳请求中发送 `profile_lease_v=1`。服务端仅对选择该能力的请求返回 `profile_lease_value`、`profile_lease_expire_at` 和 Base64 编码的 `profile_lease_signature`。签名原文格式为：

```text
neptune-profile-v1|session|UPPER_HWID|expiryUnix|timestampDecimal|sizeDecimal|UWorldDecimal
```

客户端在登录后加载目标 profile 前，结合会话令牌检查租约签名、期限、设备及镜像身份；登录前的 `/kernel-layout` 路径保持独立。旧客户端的登录和心跳响应不附加上述租约字段。

## 3. 发布与回归顺序

1. 在测试环境核对服务端的三个镜像参数、Ed25519 签名密钥和客户端公钥。
2. 验证旧客户端登录及心跳响应仍不含租约字段。
3. 验证新客户端登录、首次心跳、目标发现与目标重启；覆盖租约缺失、损坏、过期、会话或 HWID 不匹配、镜像身份不匹配，以及账号到期或被踢后的行为。
4. 验证新客户端只用内置偏移构造 profile，不读取同目录 `offsets.txt`；目标发现实际消费租约中的 `UWorld`。已从主项目移除可选文件覆盖及显式偏移学习/恢复诊断模块。
5. 先发布并检查服务端，再登记**最终 VMProtect 打包产物**的 SHA-256，最后发布新客户端；完成兼容验证前保留旧客户端的发布安排。
6. 检查最终 VMProtect 打包程序本身。`ReleasePacked` 编译产物仅是打包输入，标记存在不等于最终保护与运行效果均已验收。

客户端源码中仍含静态 `UWorld`，服务端下发的值也不是秘密；租约约束的是未篡改客户端的目标初始化流程，不构成远程可执行文件真实性证明。

## 4. 当前已验证与待核验

已验证：后端 Maven 全量测试 122 项通过；客户端 Debug 与 ReleasePacked 构建通过；ReleasePacked 输入产物中可检出租约相关 VMP 标记。

待核验：真实登录与 DMA 目标发现联调、最终 VMProtect 打包产物运行、生产数据库及服务端配置实际值。这一批改动尚未部署到服务器，也尚未发布客户端。
