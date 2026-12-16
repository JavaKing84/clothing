# 服装店扫码出入库

面向单店铺、两个库存地点的小型进销存系统。后端使用 Java 21、Spring Boot、MySQL 8.0（Flyway 迁移，无 SQLite）、Redis 与 RabbitMQ；前端使用 Vue 3 + Vite + PWA + Capacitor，支持**微信公众号 H5（免密登录 + JS-SDK 扫码）**以及**免上架手机 App（PWA 添加到桌面 / 离线队列）**。两仓可分别过账、调拨和查询。

> **使用教程**：[https://javaking84.github.io/clothing/](https://javaking84.github.io/clothing/)

## 功能亮点

1. **首页看板与待补货红点**：店主登录即看今日营业额、本周/本月销售额、今日毛利及低库存预警（≤1 件）与待核查挂账清单；导航栏实时显示待补货红点徽标。
2. **扫码出入库 & 断网自动同步**：支持手机摄像头（Capacitor / 微信 JS-SDK / WebRTC `BarcodeDetector` 三层自适应）、外接扫码枪回车，以及扫不出码时按货号选色码。整箱/逐件入库支持撤销上一扫；出库支持余量校验与挂账引导；断网时单据持久化在 IndexedDB，联网后按原账号与原仓库自动补传。
3. **盘点、挂账、退换货与两店调拨**：支持快照账面并逐件扫码盘点出差异清单；实物找不到可先挂账留待核查；支持退货回架/负收入留痕；两店调拨采用全序加锁，同事务一出一入防死锁。
4. **流水冲正、多维报表与单据打印**：支持按类型/款号/日期/操作人查流水与红字冲正；提供 7 天趋势图、销量与滞销排行、供货商/店员业绩及三类 Excel 导出；支持 **58mm 热敏小票与 A4 纸张**版式打印销售小票、进货单和盘点表。
5. **微信公众号 H5 & 员工管理**：可选配置服务号 `WX_APP_ID` / `WX_APP_SECRET`，实现 `snsapi_base` 网页授权与账号绑定免密登录；店主可在「员工管理」新增店员、启停账号或重置密码。

毛利采用同仓同 SKU **最近一次有效入库单价**，未入库过时回落到建档进价；不是 FIFO 或移动加权成本。旧版只保存条码的离线记录不自动过账，请在原设备上核对。

## 部署

首次部署使用空数据库。复制 .env.example 为 .env，分别生成数据库、消息队列密码和 JWT 密钥，至少配置一个店主。生产不导入演示库存或共享账号。

~~~sh
cp .env.example .env
chmod 600 .env
# 为每个密码和 JWT_SECRET 分别生成独立值，并在 .env 填写 BOOTSTRAP_ACCOUNTS。
openssl rand -hex 32
docker compose config --quiet
docker compose up -d --build
~~~

本机入口为 [localhost:8081](http://localhost:8081)。服务默认只绑定回环地址。门店手机接入时，用可信证书的 HTTPS 反向代理转发到本机 Web 端口，并将门店 HTTPS 源加入 CORS_ORIGINS；不公开 MySQL、Redis、RabbitMQ 或管理界面。Android/iOS 连接配置见[手机构建手册](docs/Mobile_Build_Guide.md)。

已有旧版数据库：先按[升级手册](docs/Upgrade_and_Acceptance.md)校验迁移与演示账号，再启动；不要删除或重新初始化旧卷。

## AI 试衣（RabbitMQ 异步队列）

侧边栏「AI 试衣」：选店内款（自动加载款式实拍主图与当前仓库各色码余量）或上传服装图，再传模特/顾客照片或选用 3 套内置标准模特，提交后写入 `msg_outbox` 并投递到 RabbitMQ `q.tryon.generate` 异步队列并发生成效果图，前端自动轮询进度并支持下载发给顾客或一键去开单。店主与店员都有 `tryon:use` 权限，每人每日额度默认 20 次（只计成功生成）。

对接任何 OpenAI 兼容图像端点，在 .env 配置后重启即生效；未配置外部 Key 时默认开启 `AI_TRYON_DEMO_FALLBACK=true`（走本地合成搭配图卡预览跑通完整异步队列）：

~~~sh
AI_TRYON_BASE_URL=https://api.openai.com/v1   # 或 https://dashscope.aliyuncs.com/compatible-mode/v1 等
AI_TRYON_API_KEY=sk-...
AI_TRYON_MODEL=gpt-image-1                    # 或 qwen-image 等模型名
AI_TRYON_DAILY_QUOTA=20
AI_TRYON_DEMO_FALLBACK=true
~~~

前端已将图片压缩到长边 1280 再上传；任务全部落库（`biz_tryon_task`），消费者采用原子抢占（`claimQueued`）防重复生成，失败与超时也会留痕可查。

## 验证

~~~sh
npm --prefix frontend ci
npm --prefix frontend run build
# DB_URL 必须指向专用测试数据库；用 DB_USER/DB_PASSWORD/REDIS_PORT 指定本地测试服务。
mvn -f backend/pom.xml test
~~~

集成测试通过真实 HTTP 请求和 MySQL/Redis 验证两人争抢末件、重放幂等、整单失败回滚、原仓入账、进价权限、停用账号及实收口径。测试夹具只从测试资源载入，异步 MQ 投递需单独验证。
