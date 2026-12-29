<script setup lang="ts">
import { copyText } from '../../utils/clipboard'
import { computed, onMounted, ref } from 'vue'

/* ═══════════════════════════════════════════════════════════════
   Neptune 客户端 API 文档
   只收录本平台真实存在的接口：账号注册/登录/心跳/改密/退出 + 卡密充值/查询。
   没有多应用、点数卡、解绑扣费、权益会员、云逻辑、问卷等模块。
   ═══════════════════════════════════════════════════════════════ */

interface Param {
  name: string
  in: 'body' | 'header' | 'query'
  type: string
  required: boolean
  desc: string
}

interface Api {
  id: string
  method: 'GET' | 'POST'
  path: string
  title: string
  desc: string
  params?: Param[]
  reqSample?: string
  resSample: string
  notes?: string[]
}

interface Group {
  id: string
  name: string
  icon: 'account' | 'card' | 'shield'
  apis: Api[]
}

const BASE = 'http://127.0.0.1:8081/api/v1/client'

const groups = ref<Group[]>([
  {
    id: 'account',
    name: '账号 API',
    icon: 'account',
    apis: [
      {
        id: 'register',
        method: 'POST',
        path: '/register',
        title: '注册账号',
        desc: '注册 Neptune 账号。用户名 3–32 位字母/数字/下划线，密码至少 6 位。首次注册会自动绑定设备指纹。',
        params: [
          { name: 'username', in: 'body', type: 'string', required: true, desc: '用户名，3–32 位字母/数字/下划线' },
          { name: 'password', in: 'body', type: 'string', required: true, desc: '密码，至少 6 位' },
          { name: 'hwid', in: 'body', type: 'string', required: false, desc: '设备指纹（64 位十六进制 SHA-256），留空则不绑定' },
          { name: 'device_components', in: 'body', type: 'object', required: false, desc: '5 项采集值，用于后续换硬件时的模糊匹配' },
          { name: 'client_ip', in: 'body', type: 'string', required: false, desc: '旧版兼容字段，服务端忽略；来源 IP 从可信请求头解析' },
        ],
        reqSample:
          'POST /api/v1/client/register HTTP/1.1\n' +
          'Host: 127.0.0.1:8081\n' +
          'Content-Type: application/json\n\n' +
          '{\n' +
          '  "username": "player001",\n' +
          '  "password": "MyPass@2026",\n' +
          '  "hwid": "HWID-A1B2-C3D4"\n' +
          '}',
        resSample:
          '{\n' +
          '  "ok": true,\n' +
          '  "user_id": 12,\n' +
          '  "username": "player001"\n' +
          '}',
        notes: [
          '用户名重复返回「用户名已被占用」。',
          '设备指纹命中黑名单时直接拒绝，并写入登录日志。',
        ],
      },
      {
        id: 'trial',
        method: 'POST',
        path: '/trial',
        title: '领取设备试用',
        desc: '为已注册账号和当前设备领取一次固定到期试用。同一账号、同一设备重复请求会返回原到期时间，不延长试用；账号和设备均各限一份。成功后调用 login 获取 session_id；签名开启时与 login 共用一次性 challenge 和请求签名流程。',
        params: [
          { name: 'username', in: 'body', type: 'string', required: true, desc: '已注册账号用户名' },
          { name: 'password', in: 'body', type: 'string', required: true, desc: '账号密码' },
          { name: 'hwid', in: 'body', type: 'string', required: true, desc: '服务端归一化后长度为 1–128 的设备指纹；与 challenge 和 X-Np-Hwid 使用一致值' },
          { name: 'device_components', in: 'body', type: 'object', required: false, desc: '设备组件采集值，用于设备识别' },
          { name: 'X-Np-Ts', in: 'header', type: 'string', required: true, desc: '签名开启时必填：Unix 秒级时间戳，与 login 签名流程相同' },
          { name: 'X-Np-Seq', in: 'header', type: 'string', required: true, desc: '签名开启时必填：递增请求序号' },
          { name: 'X-Np-Hwid', in: 'header', type: 'string', required: true, desc: '签名开启时必填：与请求体及 challenge 绑定的设备指纹一致' },
          { name: 'X-Np-Nonce', in: 'header', type: 'string', required: true, desc: '签名开启时必填：本次新申请 challenge 返回的 nonce_id，仅使用一次' },
          { name: 'X-Np-Sig', in: 'header', type: 'string', required: true, desc: '签名开启时必填：按现有 login 签名实现，对本次 trial 路径与请求体计算的签名' },
        ],
        reqSample:
          'POST /api/v1/client/trial HTTP/1.1\n' +
          'Host: 127.0.0.1:8081\n' +
          'Content-Type: application/json\n' +
          'X-Np-Ts: <unix_seconds>\n' +
          'X-Np-Seq: <increasing_sequence>\n' +
          'X-Np-Hwid: HWID-A1B2-C3D4\n' +
          'X-Np-Nonce: <nonce_id_from_new_challenge>\n' +
          'X-Np-Sig: <signature_for_trial_path_and_exact_body>\n\n' +
          '{\n' +
          '  "username": "player001",\n' +
          '  "password": "MyPass@2026",\n' +
          '  "hwid": "HWID-A1B2-C3D4",\n' +
          '  "device_components": { "machine_guid": "...", "volume_serial": "..." }\n' +
          '}',
        resSample:
          '{\n' +
          '  "ok": true,\n' +
          '  "trial_expire_at": "2026-12-16T04:04:39",\n' +
          '  "remain_seconds": 1800,\n' +
          '  "next_action": "login"\n' +
          '}',
        notes: [
          'sign.enabled=true 时，先按 login 共用的签名流程调用 GET /api/v1/client/challenge?hwid=当前设备指纹，再把返回的 nonce_id 放入 X-Np-Nonce。示例头中的占位值需替换为真实时间戳、序号、nonce_id 和本次请求签名。',
          'nonce 仅使用一次，默认有效期 60 秒。trial 与后续 login 各申请自己的新 challenge，不复用 nonce。签名或 nonce 校验失败会在进入试用业务前返回错误。',
          '成功响应 next_action=login；随后调用 POST /api/v1/client/login 获取 session_id。trial 本身不创建登录会话。',
          '同一账号、同一设备可幂等重复领取，返回原 trial_expire_at，不延长试用；同一设备更换账号，或同一账号更换设备，均不产生第二份试用。',
          '试用权益独立记录，不覆盖或缩短已有付费授权时长。',
          'HTTP 403，code=trial_disabled：试用开关关闭。HTTP 409，code=trial_already_claimed：设备或账号已领取过试用且本次不是原账号、原设备的幂等请求。',
          'HTTP 401：账号或密码错误，返回原 error 字段；hwid 归一化后为空或超过 128 字符时返回参数业务错误。设备与已绑定设备不同且尚未解绑时，HTTP 403，code=unbind_required。',
        ],
      },
      {
        id: 'login',
        method: 'POST',
        path: '/login',
        title: '账号登录',
        desc: '登录成功后返回会话令牌 session_id（默认 30 分钟），并返回该账号名下所有有效卡密。',
        params: [
          { name: 'username', in: 'body', type: 'string', required: true, desc: '用户名' },
          { name: 'password', in: 'body', type: 'string', required: true, desc: '密码' },
          { name: 'hwid', in: 'body', type: 'string', required: false, desc: '设备指纹（64 位十六进制 SHA-256）' },
          { name: 'device_components', in: 'body', type: 'object', required: false, desc: '5 项采集值：machine_guid / volume_serial / smbios_uuid / baseboard_serial / cpu_sig（用于模糊匹配）' },
          { name: 'client_ip', in: 'body', type: 'string', required: false, desc: '旧版兼容字段，服务端忽略；同网络判定使用可信请求来源 IP' },
        ],
        reqSample:
          'POST /api/v1/client/login HTTP/1.1\n' +
          'Host: 127.0.0.1:8081\n' +
          'Content-Type: application/json\n\n' +
          '{\n' +
          '  "username": "player001",\n' +
          '  "password": "MyPass@2026",\n' +
          '  "hwid": "HWID-A1B2-C3D4"\n' +
          '}',
        resSample:
          '{\n' +
          '  "ok": true,\n' +
          '  "session_id": "czXdrMc55ot8srVEFSWBFxnzJFDAqfa6",\n' +
          '  "expire_at": "2026-12-02T12:17:25",\n' +
          '  "ttl_minutes": 30,\n' +
          '  "user": {\n' +
          '    "id": 12,\n' +
          '    "username": "player001",\n' +
          '    "machine_code": "HWID-A1B2-C3D4"\n' +
          '  },\n' +
          '  "cards": [\n' +
          '    {\n' +
          '      "code": "D30-EF4DCC9DCD2ED98540226CA59DAA7D73",\n' +
          '      "expire_time": "2027-01-09T00:44:49",\n' +
          '      "duration_days": 30,\n' +
          '      "remain_minutes": 53219\n' +
          '    }\n' +
          '  ]\n' +
          '}',
        notes: [
          '校验顺序：黑名单 → 账号密码 → 账号封停 → 设备指纹。',
          '【同网络换机】机器码变了但 IP 没变 → 自动免费重绑，响应带 "rebind": "auto_same_ip"。',
          '【换网络换机】机器码和 IP 都变了 → 403，code=unbind_required：需先解绑（自助扣时长 / 找代理免费）。',
          '设备指纹不一致且不满足上面两条 → 403，code=device_mismatch。',
          '登录成功/失败都会写入登录日志，内部系统「用户日志」可查。',
          '开启登录频率限制后，按关联活卡分别统计滚动 60 分钟内的成功登录：前 N 次允许，第 N+1 次返回 HTTP 403，code=login_frequency_locked，持久封禁超过阈值的关联卡并踢出现有会话。失败登录和心跳不计数。',
          '手动封卡返回 HTTP 403，code=card_disabled，并携带 reason 说明封禁原因。',
          '解封需由有权限的所属代理线人员或超级管理员通过后台专用入口操作；上级手动封卡仅封卡者本人、其上级或超级管理员可解，所属下级、兄弟代理与跨线代理无权解封。',
        ],
      },
      {
        id: 'heartbeat',
        method: 'POST',
        path: '/heartbeat',
        title: '心跳续期',
        desc: '保持会话有效。建议每 5 分钟调用一次。管理员踢下线后，下一次心跳立即返回 401。',
        params: [
          { name: 'session_id', in: 'body', type: 'string', required: true, desc: '登录返回的会话令牌' },
          { name: 'hwid', in: 'body', type: 'string', required: false, desc: '设备指纹；与会话不一致会被拒绝' },
        ],
        reqSample:
          'POST /api/v1/client/heartbeat HTTP/1.1\n' +
          'Host: 127.0.0.1:8081\n' +
          'Content-Type: application/json\n\n' +
          '{\n' +
          '  "session_id": "czXdrMc55ot8srVEFSWBFxnzJFDAqfa6",\n' +
          '  "hwid": "HWID-A1B2-C3D4"\n' +
          '}',
        resSample:
          '{\n' +
          '  "ok": true,\n' +
          '  "expire_at": "2026-12-02T12:17:25",\n' +
          '  "remain_minutes": 29\n' +
          '}',
        notes: [
          '会话过期、被踢下线、主动退出都会返回 401，需要重新登录。',
        ],
      },
      {
        id: 'password',
        method: 'POST',
        path: '/password',
        title: '修改密码',
        desc: '校验旧密码后更新。修改成功会踢掉该账号所有在线会话。',
        params: [
          { name: 'username', in: 'body', type: 'string', required: true, desc: '用户名' },
          { name: 'old_password', in: 'body', type: 'string', required: true, desc: '旧密码' },
          { name: 'new_password', in: 'body', type: 'string', required: true, desc: '新密码，至少 6 位' },
        ],
        reqSample:
          'POST /api/v1/client/password HTTP/1.1\n' +
          'Host: 127.0.0.1:8081\n' +
          'Content-Type: application/json\n\n' +
          '{\n' +
          '  "username": "player001",\n' +
          '  "old_password": "MyPass@2026",\n' +
          '  "new_password": "NewPass@2026"\n' +
          '}',
        resSample: '{\n  "ok": true\n}',
        notes: ['改密后旧 session_id 立即失效，需用新密码重新登录。'],
      },
      {
        id: 'logout',
        method: 'POST',
        path: '/logout',
        title: '退出登录',
        desc: '注销当前会话。客户端关闭时应调用，便于内部系统「在线会话」实时反映。',
        params: [
          { name: 'session_id', in: 'body', type: 'string', required: true, desc: '要注销的会话令牌' },
          { name: 'reason', in: 'body', type: 'string', required: false, desc: '退出原因，默认「主动退出」' },
        ],
        reqSample:
          'POST /api/v1/client/logout HTTP/1.1\n' +
          'Host: 127.0.0.1:8081\n' +
          'Content-Type: application/json\n\n' +
          '{\n' +
          '  "session_id": "czXdrMc55ot8srVEFSWBFxnzJFDAqfa6"\n' +
          '}',
        resSample: '{\n  "ok": true\n}',
      },
    ],
  },
  {
    id: 'card',
    name: '卡密 API',
    icon: 'card',
    apis: [
      {
        id: 'redeem',
        method: 'POST',
        path: '/redeem',
        title: '卡密充值',
        desc: '用卡密为本机充值时长。带 session_id 时会先校验会话有效性与黑名单；不带则只校验卡密本身。',
        params: [
          { name: 'code', in: 'body', type: 'string', required: true, desc: '卡密码，例如 D30-XXXX...' },
          { name: 'machine_code', in: 'body', type: 'string', required: true, desc: '设备指纹，卡密绑定到该设备' },
          { name: 'session_id', in: 'body', type: 'string', required: false, desc: '会话令牌；推荐携带，可拦截被踢/过期/黑名单' },
          { name: 'client_ip', in: 'body', type: 'string', required: false, desc: '旧版兼容字段，服务端忽略；来源 IP 取可信请求来源' },
        ],
        reqSample:
          'POST /api/v1/client/redeem HTTP/1.1\n' +
          'Host: 127.0.0.1:8081\n' +
          'Content-Type: application/json\n\n' +
          '{\n' +
          '  "session_id": "czXdrMc55ot8srVEFSWBFxnzJFDAqfa6",\n' +
          '  "code": "D30-EF4DCC9DCD2ED98540226CA59DAA7D73",\n' +
          '  "machine_code": "HWID-A1B2-C3D4"\n' +
          '}',
        resSample:
          '{\n' +
          '  "ok": true,\n' +
          '  "code": "D30-EF4DCC9DCD2ED98540226CA59DAA7D73",\n' +
          '  "type_name": "月卡-30天",\n' +
          '  "duration_days": 30,\n' +
          '  "expire_time": "2027-01-09T00:44:49",\n' +
          '  "first_activation": true,\n' +
          '  "remain_days": 30\n' +
          '}',
        notes: [
          '卡密状态为「未使用」时首次激活，绑定 machine_code。',
          '已激活的卡需要在同一设备上续期，换设备会被拒绝。',
          '卡密被封停、已过期、已达最大绑定数都会返回对应错误。',
        ],
      },
      {
        id: 'status',
        method: 'GET',
        path: '/status',
        title: '卡密状态查询',
        desc: '只读查询卡密当前状态与到期时间，不产生任何副作用（不激活、不绑定）。',
        params: [
          { name: 'code', in: 'query', type: 'string', required: true, desc: '卡密码' },
        ],
        reqSample:
          'GET /api/v1/client/status?code=D30-EF4DCC9DCD2ED98540226CA59DAA7D73 HTTP/1.1\n' +
          'Host: 127.0.0.1:8081',
        resSample:
          '{\n' +
          '  "ok": true,\n' +
          '  "code": "D30-EF4DCC9DCD2ED98540226CA59DAA7D73",\n' +
          '  "status": "activated",\n' +
          '  "status_text": "生效中",\n' +
          '  "type_name": "月卡-30天",\n' +
          '  "expire_time": "2027-01-09T00:44:49",\n' +
          '  "remain_days": 30\n' +
          '}',
        notes: ['适合启动时先查一次，避免把已过期/已封停的卡拿去充值。'],
      },
    ],
  },
  {
    id: 'security',
    name: '设备与安全 API',
    icon: 'shield',
    apis: [
      {
        id: 'challenge',
        method: 'GET',
        path: '/challenge',
        title: '获取一次性挑战',
        desc: '签名模式开启后，登录/试用/充值/解绑/改密必须先取 challenge：服务端发的 nonce 一次性有效（默认 60 秒），抓包重放会直接失败。',
        params: [
          { name: 'hwid', in: 'query', type: 'string', required: true, desc: '设备指纹（挑战与该指纹绑定）' },
          { name: 'seq', in: 'query', type: 'number', required: false, desc: '请求序号，单调递增' },
        ],
        reqSample:
          'GET /api/v1/client/challenge?hwid=A1B2...&seq=17 HTTP/1.1\n' +
          'Host: 127.0.0.1:8081',
        resSample:
          '{\n' +
          '  "challenge": "b3f1...(64 hex)",\n' +
          '  "nonce_id": "n9a2...(32 hex)",\n' +
          '  "exp": 1796913060,\n' +
          '  "key_id": "v1"\n' +
          '}',
        notes: [
          'sign.enabled=true 时才强制执行；关闭时接口仍可用。',
          '同一 hwid 60 秒内最多申请 6 次。',
          '签名校验通过后才消费 nonce，坏签名耗不掉别人的挑战。',
        ],
      },
      {
        id: 'unbind',
        method: 'POST',
        path: '/unbind',
        title: '解绑设备（自助，扣授权时长）',
        desc: '把账号与卡从当前设备上释放。自助解绑默认扣 72 小时授权（可配），不限次数；同一网络换机不需要走这里（登录会自动重绑）。',
        params: [
          { name: 'username', in: 'body', type: 'string', required: true, desc: '账号' },
          { name: 'password', in: 'body', type: 'string', required: true, desc: '密码' },
          { name: 'client_ip', in: 'body', type: 'string', required: false, desc: '旧版兼容字段，服务端忽略；来源 IP 取可信请求来源' },
        ],
        reqSample:
          'POST /api/v1/client/unbind HTTP/1.1\n' +
          'Host: 127.0.0.1:8081\n' +
          'Content-Type: application/json\n\n' +
          '{\n' +
          '  "username": "player001",\n' +
          '  "password": "MyPass@2026"\n' +
          '}',
        resSample:
          '{\n' +
          '  "ok": true,\n' +
          '  "deduct_hours": 72,\n' +
          '  "account_expire_at": "2027-01-06T00:44:49",\n' +
          '  "released_cards": 2,\n' +
          '  "revoked_devices": 1\n' +
          '}',
        notes: [
          '账号在线时返回 409：先退出程序（会话过期或主动 logout）再解绑。',
          '扣时长从账号有效期与名下卡各扣一次，扣到当天为止不会出现负数。',
          '代理解绑走 POST /api/v1/agent/cards/{id}/unbind，免费、不扣时长。',
        ],
      },
      {
        id: 'pinReport',
        method: 'POST',
        path: '/pin-report',
        title: '证书 pin 上报',
        desc: '客户端每次握手后上报自己带的 pin 集合与实际看到的 SPKI。服务端只记录并在异常时写风控，不改变授权结果。',
        params: [
          { name: 'session_id', in: 'body', type: 'string', required: false, desc: '会话令牌（带了才能归属到账号）' },
          { name: 'pin_set_hash', in: 'body', type: 'string', required: true, desc: '客户端内置 pin 集合摘要（16 字符）' },
          { name: 'cert_spki', in: 'body', type: 'string', required: false, desc: '本次握手看到的 SPKI 摘要' },
          { name: 'result', in: 'body', type: 'string', required: true, desc: 'ok / unpinned / chain_fail' },
        ],
        reqSample:
          'POST /api/v1/client/pin-report HTTP/1.1\n' +
          'Host: 127.0.0.1:8081\n' +
          'Content-Type: application/json\n\n' +
          '{\n' +
          '  "pin_set_hash": "abc123def456abcd",\n' +
          '  "cert_spki": "sha256/AAAA=",\n' +
          '  "result": "ok"\n' +
          '}',
        resSample: '{ "ok": true }',
        notes: [
          'chain_fail 写 high 级风控（真 MITM 特征）。',
          'unpinned 只写 low 级：多数是自己换了证书。',
          '内部系统「证书 Pin」页按 pin 集合统计，用于轮换灰度。',
        ],
      },
      {
        id: 'trustReport',
        method: 'POST',
        path: '/trust-report',
        title: '信任分上报',
        desc: '客户端把分散校验结果（响应验签、pin 命中、代码段哈希等）上报，服务端按分数下发功能开关，而不是直接踢人。',
        params: [
          { name: 'session_id', in: 'body', type: 'string', required: false, desc: '会话令牌（低分告警需要它才能归属账号）' },
          { name: 'score', in: 'body', type: 'number', required: true, desc: '0~100 信任分' },
          { name: 'missing', in: 'body', type: 'array', required: false, desc: '缺失项，例如 ["pin","code_hash"]' },
          { name: 'items', in: 'body', type: 'object', required: false, desc: '各项明细，例如 {"pin":true}' },
        ],
        reqSample:
          'POST /api/v1/client/trust-report HTTP/1.1\n' +
          'Host: 127.0.0.1:8081\n' +
          'Content-Type: application/json\n\n' +
          '{\n' +
          '  "session_id": "czXdr...",\n' +
          '  "score": 30,\n' +
          '  "missing": ["pin"]\n' +
          '}',
        resSample:
          '{\n' +
          '  "ok": true,\n' +
          '  "min_score": 60,\n' +
          '  "features": { "aimbot": false, "esp": false, "map": true }\n' +
          '}',
        notes: [
          '低于 min_score 只关功能、不立刻踢人（不给补丁者即时反馈）。',
          '带 session_id 时低分同时写 risk_alert（rule=trust_low）。',
          'trust.enabled=false 时仅记录，行为与改造前一致。',
        ],
      },
    ],
  },
  {
    id: 'kernel',
    name: '内核布局 API',
    icon: 'shield',
    apis: [
      {
        id: 'kernel-layout-get',
        method: 'GET',
        path: '/kernel-layout?guid=248AB5CD0A913049450C64B1067C7A93&age=1',
        title: '查询内核布局',
        desc: '客户端内置 GUID+Age 表未命中时按需查询单条 _EPROCESS 布局；无需登录，走现有客户端请求签名。',
        params: [
          { name: 'guid', in: 'query', type: 'string', required: true, desc: '32 位十六进制 ntkrnlmp.pdb GUID' },
          { name: 'age', in: 'query', type: 'number', required: true, desc: 'PDB Age，必须大于 0' },
        ],
        resSample:
          '{\n' +
          '  "ok": true,\n' +
          '  "found": true,\n' +
          '  "guid": "AA8FA4A74EFDDFBC0C94E218EF60D1B7",\n' +
          '  "age": 1,\n' +
          '  "pdb_name": "ntkrnlmp.pdb",\n' +
          '  "eprocess_size": 2624,\n' +
          '  "pid": 1088,\n' +
          '  "vm": 1664,\n' +
          '  "section_base": 1312,\n' +
          '  "create_time": 1128,\n' +
          '  "working_set": 136,\n' +
          '  "support_kind": "full"\n' +
          '}',
        notes: [
          '未命中返回 {"ok":true,"found":false}（HTTP 200）。',
          'guid 非法返回 HTTP 400；working_set 是 instance + working_set 的合成值。',
        ],
      },
      {
        id: 'kernel-layout-upload',
        method: 'POST',
        path: '/kernel-layout',
        title: '上传内核布局',
        desc: '客户端首次适配新内核成功后自动上传布局记录；只插入不覆盖已有记录，新记录直接启用。',
        params: [
          { name: 'guid', in: 'body', type: 'string', required: true, desc: '32 位十六进制 GUID' },
          { name: 'image_age', in: 'body', type: 'number', required: true, desc: 'PDB Age' },
          { name: 'pdb_name', in: 'body', type: 'string', required: false, desc: '默认 ntkrnlmp.pdb' },
          { name: 'eprocess_size', in: 'body', type: 'number', required: true, desc: '_EPROCESS 大小' },
          { name: 'pid', in: 'body', type: 'number', required: true, desc: 'UniqueProcessId 偏移' },
          { name: 'vm', in: 'body', type: 'number', required: true, desc: 'Vm 偏移' },
          { name: 'section_base', in: 'body', type: 'number', required: true, desc: 'SectionBaseAddress 偏移' },
          { name: 'create_time', in: 'body', type: 'number', required: true, desc: 'CreateTime 偏移' },
          { name: 'working_set', in: 'body', type: 'number', required: true, desc: 'WorkingSet 原始偏移' },
          { name: 'full_size', in: 'body', type: 'number', required: false, desc: '_MMSUPPORT_FULL 大小' },
          { name: 'instance', in: 'body', type: 'number', required: false, desc: '_MMSUPPORT_FULL.Instance 偏移' },
          { name: 'instance_size', in: 'body', type: 'number', required: false, desc: '_MMSUPPORT_INSTANCE 大小' },
          { name: 'working_set_width', in: 'body', type: 'number', required: false, desc: '通常为 8' },
          { name: 'support_kind', in: 'body', type: 'string', required: false, desc: 'full 或 legacy' },
        ],
        reqSample:
          'POST /api/v1/client/kernel-layout HTTP/1.1\n' +
          'Host: 127.0.0.1:8081\n' +
          'Content-Type: application/json\n\n' +
          '{\n' +
          '  "guid": "248AB5CD0A913049450C64B1067C7A93",\n' +
          '  "image_age": 1,\n' +
          '  "pdb_name": "ntkrnlmp.pdb",\n' +
          '  "eprocess_size": 2624,\n' +
          '  "pid": 1088,\n' +
          '  "vm": 1664,\n' +
          '  "section_base": 1312,\n' +
          '  "create_time": 1128,\n' +
          '  "working_set": 136,\n' +
          '  "full_size": 320,\n' +
          '  "instance": 0,\n' +
          '  "instance_size": 192,\n' +
          '  "working_set_width": 8,\n' +
          '  "support_kind": "full"\n' +
          '}',
        resSample:
          '{\n' +
          '  "ok": true,\n' +
          '  "inserted": true,\n' +
          '  "existed": false,\n' +
          '  "guid": "248AB5CD0A913049450C64B1067C7A93",\n' +
          '  "age": 1\n' +
          '}',
        notes: [
          '已存在时返回 {"ok":true,"inserted":false,"existed":true,...}，不覆盖管理员维护的数据。',
          '无需登录，走现有 /api/v1/client/** 请求 HMAC 签名与响应 Ed25519 签名；同一 HWID/IP 10 分钟最多 5 次。',
          '服务端校验 GUID、age、偏移字段不越界、support_kind 为 full/legacy；上传者 HWID/IP 写入后端日志。',
        ],
      },
    ],
  },
])

const activeId = ref('register')
const keyword = ref('')
const copied = ref('')

const allApis = computed(() => groups.value.flatMap((g) => g.apis.map((a) => ({ ...a, group: g.name }))))

const filteredGroups = computed(() => {
  const k = keyword.value.trim().toLowerCase()
  if (!k) return groups.value
  return groups.value
    .map((g) => ({
      ...g,
      apis: g.apis.filter(
        (a) =>
          a.title.toLowerCase().includes(k) ||
          a.path.toLowerCase().includes(k) ||
          a.method.toLowerCase().includes(k) ||
          a.desc.toLowerCase().includes(k)
      ),
    }))
    .filter((g) => g.apis.length > 0)
})

const activeApi = computed(() => allApis.value.find((a) => a.id === activeId.value) || allApis.value[0])

/** 点击左侧 → 滚动到对应接口 */
function selectApi(id: string) {
  activeId.value = id
  const el = document.getElementById(`api-${id}`)
  if (el) {
    const top = el.getBoundingClientRect().top + window.scrollY - 78
    window.scrollTo({ top, behavior: 'smooth' })
  }
}

/** 滚动时左侧高亮跟随（scroll spy） */
let observer: IntersectionObserver | null = null
function setupSpy() {
  if (observer) observer.disconnect()
  const cards = document.querySelectorAll<HTMLElement>('.api-card')
  if (!cards.length) return
  observer = new IntersectionObserver(
    (entries) => {
      const visible = entries
        .filter((e) => e.isIntersecting)
        .sort((a, b) => a.boundingClientRect.top - b.boundingClientRect.top)
      if (visible.length) {
        const id = visible[0].target.id.replace('api-', '')
        if (id) activeId.value = id
      }
    },
    { rootMargin: '-80px 0px -60% 0px', threshold: 0 }
  )
  cards.forEach((c) => observer!.observe(c))
}

async function copy(text: string, tag: string) {
  try {
  await copyText(text)
    copied.value = tag
    setTimeout(() => (copied.value = ''), 1400)
  } catch {
    // 忽略
  }
}

function methodClass(m: string) {
  return m === 'GET' ? 'is-get' : 'is-post'
}

onMounted(() => {
  activeId.value = 'register'
  requestAnimationFrame(setupSpy)
})
</script>

<template>
  <div class="admin-page docs-page">
    <!-- 页头 -->
    <header class="a-head a-rise">
      <div class="a-head-main hero-copy">
        <div class="hero-eyebrow"><span class="hero-pulse"></span> SUPER ADMIN · API REFERENCE</div>
        <h1 class="a-title">API 文档</h1>
        <p class="hero-sub">Neptune 客户端对接接口 · 共 {{ allApis.length }} 个</p>
      </div>
    </header>

    <div class="docs-layout">
      <!-- 左侧目录 -->
      <aside class="docs-nav a-rise">
        <div class="nav-search">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="2" stroke-linecap="round">
            <circle cx="11" cy="11" r="7" /><path d="m20 20-3.5-3.5" />
          </svg>
          <input v-model="keyword" placeholder="搜索接口…" />
        </div>

        <div class="nav-body">
          <div v-for="g in filteredGroups" :key="g.id" class="nav-group">
            <div class="nav-group-title">
              <svg v-if="g.icon === 'account'" width="12" height="12" viewBox="0 0 24 24" fill="none"
                   stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
                <path d="M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2" />
                <circle cx="12" cy="7" r="4" />
              </svg>
              <svg v-else-if="g.icon === 'shield'" width="12" height="12" viewBox="0 0 24 24" fill="none"
                   stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
                <path d="M12 2 4 6v6c0 5 3.5 8.5 8 10 4.5-1.5 8-5 8-10V6l-8-4z" />
              </svg>
              <svg v-else width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                   stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
                <path d="M3 8a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2 2 2 0 0 0 0 4 2 2 0 0 0 0 4 2 2 0 0 1-2 2H5a2 2 0 0 1-2-2 2 2 0 0 0 0-4 2 2 0 0 0 0-4z" />
              </svg>
              {{ g.name }}
              <span class="nav-count">{{ g.apis.length }}</span>
            </div>
            <button
              v-for="a in g.apis"
              :key="a.id"
              class="nav-item"
              :class="{ 'is-active': activeId === a.id }"
              @click="selectApi(a.id)"
            >
              <span class="m-tag" :class="methodClass(a.method)">{{ a.method }}</span>
              <span class="nav-text">{{ a.title }}</span>
            </button>
          </div>

          <div v-if="!filteredGroups.length" class="nav-empty">没有匹配的接口</div>
        </div>
      </aside>

      <!-- 右侧内容：全部接口平铺，滚动查看 -->
      <main class="docs-body a-rise">
        <!-- 概述 -->
        <section class="doc-card">
          <h2 class="doc-h2">Base URL</h2>
          <div class="code-line">
            <code>{{ BASE }}</code>
            <button class="copy-btn" :class="{ 'is-done': copied === 'base' }" @click="copy(BASE, 'base')">
              <svg v-if="copied !== 'base'" width="13" height="13" viewBox="0 0 24 24" fill="none"
                   stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
                <rect x="9" y="9" width="12" height="12" rx="2" />
                <path d="M5 15V5a2 2 0 0 1 2-2h10" />
              </svg>
              <svg v-else width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                   stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
                <path d="M20 6 9 17l-5-5" />
              </svg>
            </button>
          </div>
        </section>

        <section class="doc-card">
          <h2 class="doc-h2">认证方式</h2>
          <p class="doc-p">
            客户端接口不需要 Bearer Token。账号登录成功后返回
            <code class="inline-code">session_id</code>，后续带会话的接口把它放进请求体即可。
            卡密充值接口带不带 <code class="inline-code">session_id</code> 都能用，带上会额外校验会话与黑名单。
          </p>
          <div class="doc-tip">
            <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
              <circle cx="12" cy="12" r="9" /><path d="M12 8v4M12 16h.01" />
            </svg>
            <span>会话默认 30 分钟。管理员在「在线会话」点踢下线、或改密后，下一次心跳立即返回 401。</span>
          </div>
        </section>

        <!-- ══ 接口分组 ══ -->
        <template v-for="g in groups" :key="g.id">
          <div class="group-head" :id="'group-' + g.id">
            <svg v-if="g.icon === 'account'" width="15" height="15" viewBox="0 0 24 24" fill="none"
                 stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
              <path d="M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2" />
              <circle cx="12" cy="7" r="4" />
            </svg>
            <svg v-else-if="g.icon === 'shield'" width="15" height="15" viewBox="0 0 24 24" fill="none"
                 stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
              <path d="M12 2 4 6v6c0 5 3.5 8.5 8 10 4.5-1.5 8-5 8-10V6l-8-4z" />
            </svg>
            <svg v-else width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
              <path d="M3 8a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2 2 2 0 0 0 0 4 2 2 0 0 0 0 4 2 2 0 0 1-2 2H5a2 2 0 0 1-2-2 2 2 0 0 0 0-4 2 2 0 0 0 0-4z" />
            </svg>
            <h2>{{ g.name }}</h2>
            <span class="group-count">{{ g.apis.length }} 个接口</span>
          </div>

          <section
            v-for="a in g.apis"
            :key="a.id"
            class="doc-card api-card"
            :id="'api-' + a.id"
          >
            <!-- 接口头 -->
            <div class="api-head">
              <span class="m-tag is-lg" :class="methodClass(a.method)">{{ a.method }}</span>
              <code class="api-path">{{ a.path }}</code>
              <h3 class="api-title">{{ a.title }}</h3>
              <button class="copy-path" @click="copy(BASE + a.path, 'path-' + a.id)">
                <svg v-if="copied !== 'path-' + a.id" width="13" height="13" viewBox="0 0 24 24" fill="none"
                     stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
                  <rect x="9" y="9" width="12" height="12" rx="2" />
                  <path d="M5 15V5a2 2 0 0 1 2-2h10" />
                </svg>
                <svg v-else width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                     stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M20 6 9 17l-5-5" />
                </svg>
                复制路径
              </button>
            </div>

            <p class="doc-p" style="margin-top:12px">{{ a.desc }}</p>

            <!-- 参数表 -->
            <template v-if="a.params?.length">
              <h4 class="doc-h3">请求参数</h4>
              <div class="param-table">
                <table>
                  <thead>
                    <tr>
                      <th style="width:170px">参数名</th>
                      <th style="width:80px">位置</th>
                      <th style="width:84px">类型</th>
                      <th style="width:64px">必填</th>
                      <th>说明</th>
                    </tr>
                  </thead>
                  <tbody>
                    <tr v-for="pp in a.params" :key="pp.name">
                      <td><code class="inline-code">{{ pp.name }}</code></td>
                      <td><span class="pos-tag" :class="'is-' + pp.in">{{ pp.in }}</span></td>
                      <td class="doc-muted">{{ pp.type }}</td>
                      <td>
                        <span v-if="pp.required" class="req-tag">是</span>
                        <span v-else class="doc-muted">否</span>
                      </td>
                      <td class="doc-p-cell">{{ pp.desc }}</td>
                    </tr>
                  </tbody>
                </table>
              </div>
            </template>

            <!-- 请求示例 -->
            <template v-if="a.reqSample">
              <h4 class="doc-h3">请求示例</h4>
              <div class="code-block">
                <div class="code-head">
                  <span>HTTP</span>
                  <button class="copy-btn" :class="{ 'is-done': copied === 'req-' + a.id }"
                          @click="copy(a.reqSample!, 'req-' + a.id)">
                    <svg v-if="copied !== 'req-' + a.id" width="13" height="13" viewBox="0 0 24 24" fill="none"
                         stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
                      <rect x="9" y="9" width="12" height="12" rx="2" />
                      <path d="M5 15V5a2 2 0 0 1 2-2h10" />
                    </svg>
                    <svg v-else width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M20 6 9 17l-5-5" />
                    </svg>
                  </button>
                </div>
                <pre>{{ a.reqSample }}</pre>
              </div>
            </template>

            <!-- 响应示例 -->
            <h4 class="doc-h3">响应示例</h4>
            <div class="code-block">
              <div class="code-head">
                <span>JSON</span>
                <button class="copy-btn" :class="{ 'is-done': copied === 'res-' + a.id }"
                        @click="copy(a.resSample, 'res-' + a.id)">
                  <svg v-if="copied !== 'res-' + a.id" width="13" height="13" viewBox="0 0 24 24" fill="none"
                       stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
                    <rect x="9" y="9" width="12" height="12" rx="2" />
                    <path d="M5 15V5a2 2 0 0 1 2-2h10" />
                  </svg>
                  <svg v-else width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                       stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M20 6 9 17l-5-5" />
                  </svg>
                </button>
              </div>
              <pre>{{ a.resSample }}</pre>
            </div>

            <!-- 注意事项 -->
            <template v-if="a.notes?.length">
              <h4 class="doc-h3">注意事项</h4>
              <ul class="note-list">
                <li v-for="(n, i) in a.notes" :key="i">{{ n }}</li>
              </ul>
            </template>
          </section>
        </template>

        <!-- 错误码 -->
        <section class="doc-card">
          <h2 class="doc-h2">错误响应</h2>
          <p class="doc-p">所有失败响应统一为 <code class="inline-code">{{ '{ "error": "..." }' }}</code>，HTTP 状态码区分类型。</p>
          <div class="param-table">
            <table>
              <thead>
                <tr>
                  <th style="width:88px">状态码</th>
                  <th style="width:150px">含义</th>
                  <th>典型场景</th>
                </tr>
              </thead>
              <tbody>
                <tr>
                  <td><code class="inline-code">400</code></td>
                  <td>参数错误</td>
                  <td class="doc-p-cell">用户名格式不对、密码太短、缺少卡密码</td>
                </tr>
                <tr>
                  <td><code class="inline-code">401</code></td>
                  <td>未认证</td>
                  <td class="doc-p-cell">账号或密码错误、会话已过期、已被踢下线</td>
                </tr>
                <tr>
                  <td><code class="inline-code">403</code></td>
                  <td>禁止访问</td>
                  <td class="doc-p-cell">设备/IP 在黑名单、账号已封停、设备指纹不匹配</td>
                </tr>
                <tr>
                  <td><code class="inline-code">404</code></td>
                  <td>不存在</td>
                  <td class="doc-p-cell">账号不存在、卡密不存在</td>
                </tr>
              </tbody>
            </table>
          </div>
        </section>

        <!-- 对接流程 -->
        <section class="doc-card">
          <h2 class="doc-h2">客户端对接流程</h2>
          <div class="flow">
            <div class="flow-step">
              <span class="flow-num">1</span>
              <div>
                <b>启动</b>
                <p>读取本地 <code class="inline-code">hwid</code>（硬件指纹），没有则先生成并持久化保存。</p>
              </div>
            </div>
            <div class="flow-step">
              <span class="flow-num">2</span>
              <div>
                <b>登录</b>
                <p><code class="inline-code">POST /login</code> → 拿到 <code class="inline-code">session_id</code> 和名下卡密。</p>
              </div>
            </div>
            <div class="flow-step">
              <span class="flow-num">3</span>
              <div>
                <b>心跳</b>
                <p>每 5 分钟 <code class="inline-code">POST /heartbeat</code>。收到 401 就回登录页。</p>
              </div>
            </div>
            <div class="flow-step">
              <span class="flow-num">4</span>
              <div>
                <b>充值</b>
                <p><code class="inline-code">POST /redeem</code> 带 session_id + 卡密码 + hwid。</p>
              </div>
            </div>
            <div class="flow-step">
              <span class="flow-num">5</span>
              <div>
                <b>退出</b>
                <p>关闭前 <code class="inline-code">POST /logout</code>，内部系统会话列表实时更新。</p>
              </div>
            </div>
          </div>
        </section>
      </main>
    </div>
  </div>
</template>

<style scoped>
.docs-page { max-width: 1500px; margin: 0 auto; }

.docs-layout {
  display: grid;
  grid-template-columns: 252px minmax(0, 1fr);
  gap: 18px;
  align-items: start;
}

/* ══ 左侧目录 ══ */
.docs-nav {
  position: sticky;
  top: 74px;
  max-height: calc(100vh - 96px);
  display: flex;
  flex-direction: column;
  background: var(--a-surface);
  border: 1px solid var(--a-line);
  border-radius: var(--radius-card);
  box-shadow: none;
  overflow: hidden;
}
.nav-search {
  display: flex;
  align-items: center;
  gap: 7px;
  padding: 0 12px;
  height: 42px;
  border-bottom: 1px solid var(--a-line-faint);
  color: var(--a-ink-4);
}
.nav-search input {
  flex: 1;
  min-width: 0;
  border: none;
  outline: none;
  background: transparent;
  font-size: 12.5px;
  color: var(--a-ink);
}
.nav-search input::placeholder { color: var(--a-ink-4); }

.nav-body {
  flex: 1;
  overflow-y: auto;
  padding: 8px;
  scrollbar-width: thin;
  scrollbar-color: var(--a-line-strong) transparent;
}
.nav-body::-webkit-scrollbar { width: 5px; }
.nav-body::-webkit-scrollbar-thumb { background: var(--a-line-strong); border-radius: 3px; }

.nav-group { margin-bottom: 12px; }
.nav-group-title {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 6px 8px;
  font-size: 11px;
  font-weight: 600;
  color: var(--a-ink-3);
}
.nav-count {
  margin-left: auto;
  padding: 0 5px;
  border-radius: 4px;
  background: var(--a-bg-subtle);
  font-size: 10px;
  font-weight: 500;
  color: var(--a-ink-4);
}
.nav-item {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  height: 32px;
  margin-bottom: 2px;
  padding: 0 8px;
  border-radius: var(--radius-small);
  font-size: 12.5px;
  color: var(--a-ink-2);
  text-align: left;
  cursor: pointer;
  transition: background var(--a-dur-1) var(--a-ease), color var(--a-dur-1) var(--a-ease);
}
.nav-item:hover { background: var(--a-bg-subtle); color: var(--a-ink); }
.nav-item.is-active {
  background: var(--bg-muted);
  color: var(--a-ink);
  font-weight: 550;
  box-shadow: inset 0 0 0 1px var(--a-line-faint);
}
.nav-text {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.nav-empty { padding: 20px 10px; text-align: center; font-size: 12px; color: var(--a-ink-4); }

/* 方法标签 */
.m-tag {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 38px;
  height: 18px;
  padding: 0 5px;
  border-radius: 4px;
  font-family: var(--font-mono, ui-monospace, monospace);
  font-size: 9.5px;
  font-weight: 600;
  letter-spacing: 0.3px;
}
.m-tag.is-get { background: var(--a-success-soft); color: var(--a-success); box-shadow: inset 0 0 0 1px var(--a-success-line); }
.m-tag.is-post { background: var(--a-accent-soft); color: var(--a-accent); box-shadow: inset 0 0 0 1px var(--a-accent-line); }
.m-tag.is-lg { min-width: 48px; height: 22px; font-size: 10.5px; }

/* ══ 右侧内容 ══ */
.docs-body { display: flex; flex-direction: column; gap: 14px; min-width: 0; }

.doc-card {
  padding: 20px 22px;
  background: var(--a-surface);
  border: 1px solid var(--a-line);
  border-radius: var(--radius-card);
  box-shadow: none;
}
.doc-h2 {
  margin: 0 0 12px;
  font-size: 16px;
  font-weight: 620;
  letter-spacing: -0.2px;
  color: var(--a-ink);
}
.doc-h3 {
  margin: 20px 0 9px;
  font-size: 13px;
  font-weight: 600;
  color: var(--a-ink);
}
.doc-p {
  margin: 0 0 10px;
  font-size: 12.5px;
  line-height: 1.8;
  color: var(--a-ink-2);
}
.doc-muted { font-size: 12px; color: var(--a-ink-4); }
.doc-p-cell { font-size: 12px; line-height: 1.7; color: var(--a-ink-2); }

/* 接口卡片 */
.api-card { scroll-margin-top: 78px; }

.api-head {
  display: flex;
  align-items: center;
  gap: 9px;
  flex-wrap: wrap;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--a-line-faint);
}
.api-path {
  padding: 2px 7px;
  border-radius: var(--radius-tiny);
  background: var(--a-bg-subtle);
  box-shadow: inset 0 0 0 1px var(--a-line-faint);
  font-family: var(--font-mono, ui-monospace, monospace);
  font-size: 11.5px;
  color: var(--a-ink-2);
  white-space: nowrap;
}
.api-title {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  letter-spacing: -0.15px;
  color: var(--a-ink);
}
.copy-path {
  margin-left: auto;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 26px;
  padding: 0 9px;
  border-radius: var(--radius-small);
  font-size: 11.5px;
  color: var(--a-ink-3);
  cursor: pointer;
  transition: background var(--a-dur-1) var(--a-ease), color var(--a-dur-1) var(--a-ease);
}
.copy-path:hover { background: var(--a-bg-subtle); color: var(--a-ink); }

/* 分组标题 */
.group-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 10px 0 0;
  padding: 0 2px;
  scroll-margin-top: 78px;
  color: var(--a-ink);
}
.group-head h2 {
  margin: 0;
  font-size: 16px;
  font-weight: 620;
  letter-spacing: -0.2px;
}
.group-head > svg { color: var(--a-ink-3); }
.group-count {
  padding: 1px 7px;
  border-radius: var(--radius-tiny);
  background: var(--a-bg-subtle);
  box-shadow: inset 0 0 0 1px var(--a-line-faint);
  font-size: 10.5px;
  font-weight: 500;
  color: var(--a-ink-4);
}

.inline-code {
  padding: 1px 5px;
  border-radius: 4px;
  background: var(--a-bg-subtle);
  box-shadow: inset 0 0 0 1px var(--a-line-faint);
  font-family: var(--font-mono, ui-monospace, monospace);
  font-size: 11.5px;
  color: var(--a-ink);
}

/* 单行代码 */
.code-line {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 9px 12px;
  border-radius: var(--radius-control);
  background: var(--a-bg-subtle);
  box-shadow: inset 0 0 0 1px var(--a-line-faint);
}
.code-line code {
  flex: 1;
  min-width: 0;
  overflow-x: auto;
  font-family: var(--font-mono, ui-monospace, monospace);
  font-size: 12px;
  color: var(--a-ink);
  white-space: nowrap;
}

/* 代码块 */
.code-block {
  border-radius: var(--radius-control);
  overflow: hidden;
  background: var(--bg-layout);
  border: 1px solid var(--a-line);
}
.code-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 7px 12px;
  border-bottom: 1px solid var(--a-line-faint);
  background: var(--bg-muted);
  font-size: 10.5px;
  font-weight: 600;
  letter-spacing: 0.4px;
  color: var(--a-ink-4);
}
.code-block pre {
  margin: 0;
  padding: 13px 14px;
  overflow-x: auto;
  font-family: var(--font-mono, ui-monospace, SFMono-Regular, monospace);
  font-size: 11.5px;
  line-height: 1.75;
  color: var(--a-ink);
  tab-size: 2;
}
.code-block pre::-webkit-scrollbar { height: 5px; }
.code-block pre::-webkit-scrollbar-thumb { background: var(--a-line-strong); border-radius: 3px; }

.copy-btn {
  flex: none;
  width: 24px;
  height: 24px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-small);
  color: var(--a-ink-4);
  cursor: pointer;
  transition: background var(--a-dur-1) var(--a-ease), color var(--a-dur-1) var(--a-ease);
}
.copy-btn:hover { background: var(--a-line); color: var(--a-ink); }
.copy-btn.is-done { color: var(--a-success); }

/* 参数表 */
.param-table {
  border: 1px solid var(--a-line);
  border-radius: var(--radius-control);
  overflow: hidden;
  overflow-x: auto;
}
.param-table table {
  width: 100%;
  border-collapse: collapse;
  font-size: 12px;
}
.param-table thead th {
  padding: 9px 12px;
  text-align: left;
  font-size: 11.5px;
  font-weight: 600;
  color: var(--a-ink-2);
  background: var(--a-bg-subtle);
  border-bottom: 1px solid var(--a-line);
  white-space: nowrap;
}
.param-table tbody td {
  padding: 9px 12px;
  border-bottom: 1px solid var(--a-line-faint);
  vertical-align: top;
}
.param-table tbody tr:last-child td { border-bottom: none; }

.pos-tag {
  display: inline-block;
  padding: 1px 6px;
  border-radius: 4px;
  font-size: 10.5px;
  font-weight: 500;
}
.pos-tag.is-body { background: var(--a-bg-subtle); box-shadow: inset 0 0 0 1px var(--a-line-faint); color: var(--a-ink-3); }
.pos-tag.is-header { background: #f6f0ff; box-shadow: inset 0 0 0 1px #e3d4fa; color: #7c3aed; }
.pos-tag.is-query { background: var(--a-warning-soft); box-shadow: inset 0 0 0 1px var(--a-warning-line); color: var(--a-warning); }
.req-tag {
  display: inline-block;
  padding: 1px 6px;
  border-radius: 4px;
  background: var(--a-danger-soft);
  box-shadow: inset 0 0 0 1px var(--a-danger-line);
  font-size: 10.5px;
  font-weight: 500;
  color: var(--a-danger);
}

/* 提示 */
.doc-tip {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  padding: 10px 13px;
  margin-top: 10px;
  border-radius: var(--radius-control);
  background: var(--a-accent-soft);
  box-shadow: inset 0 0 0 1px var(--a-accent-line);
  font-size: 12px;
  line-height: 1.7;
  color: var(--info-text);
}
.doc-tip svg { flex: none; margin-top: 2px; }

/* 注意事项 */
.note-list {
  margin: 0;
  padding-left: 17px;
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: 12px;
  line-height: 1.75;
  color: var(--a-ink-2);
}

/* 流程 */
.flow { display: flex; flex-direction: column; gap: 12px; }
.flow-step { display: flex; gap: 12px; align-items: flex-start; }
.flow-num {
  flex: none;
  width: 22px;
  height: 22px;
  display: grid;
  place-items: center;
  border-radius: 50%;
  background: var(--a-primary);
  color: var(--btn-primary-text);
  font-size: 11px;
  font-weight: 600;
}
.flow-step b { display: block; font-size: 12.5px; font-weight: 600; color: var(--a-ink); margin-bottom: 2px; }
.flow-step p { margin: 0; font-size: 12px; line-height: 1.7; color: var(--a-ink-3); }

/* 响应式 */
@media (max-width: 1000px) {
  .docs-layout { grid-template-columns: 1fr; }
  .docs-nav {
    position: static;
    max-height: 300px;
  }
}
@media (max-width: 640px) {
  .doc-card { padding: 15px 14px; }
  .param-table table { min-width: 620px; }
}
</style>
