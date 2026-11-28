# 臂伴占位提交清单

提交人本人在官网操作。本文件不写报名凭证。

## 这一版

- 版本名:1.0.0
- versionCode:2
- 仓库:https://github.com/mumuo0x18/ArmPal
- 分支:main
- Commit ID:提交时在仓库执行 `git rev-parse HEAD`。不要把哈希写进这个文件,写进去会让哈希再变一次。
- 单测:2026-11-28,59 个,0 失败
- debug APK sha256:`06f029a29d78324531941fe209aa8eae5251f2b917b013f2c5665dc1242d75ab`
- release APK sha256:`51d0485e291249dccfd0c1509e7608213da31192c2e202185253cc70f683f303`
- 这个 release 包是在 `fbb33fd5f3f95bc133841be487095cb247484c4c` 上打的。本清单如果再提交,只改文档,不要因此重打 APK。
- APK 路径(不入库):`app/build/outputs/apk/debug/app-debug.apk`、`app/build/outputs/apk/release/app-release.apk`
- release 使用 debug 签名,只为评审安装

## 材料

- [x] 可安装包
- [x] 公开 GitHub 仓库
- [ ] 与包对应的 Commit ID 已填进提交表
- [x] 一句话简介、应用简介、操作说明(`submission-copy.md`)
- [x] 图标 1024×1024 JPG(`tools/assets_out/icon_1024.jpg`)
- [x] 海报 2560×1440 与 1024×1024(`tools/assets_out/`)
- [x] 详情图 2560×1440
- [x] AI 使用说明(`docs/AI-USAGE.md`)
- [x] 说明片 `docs/video/armpal-demo-1.0.0.mp4`：54 秒，1920×1080，1.6MB。片头写明是 11/28 的模拟器静帧，不是连续录像。11/14 的 88 秒片 `docs/video/armpal-demo-final.mp4` 仍留着
- [ ] 图标和海报仍是程序化草稿

## 已知限制(提交说明里照实写)

- 没有真机。锚点 5 米找回、空间提示音方向、真实手势精度都还没验。
- 演示模式会在 6 秒无手势后自动开始,界面标明演示,不写入统计。
- 2026-11-28 模拟器已装上 1.0.0 debug 包。语义树能读到三窗、7 日日期、暂停、重新开始、侧窗和报告开关。点「暂停」后出现「继续」；关掉侧窗后「动作纠正」消失，再打开后恢复。
- 同一个进程做了 30 分钟 soak：08:00:49 到 08:30:51，pid 始终是 3961，crash buffer 为空。演示模式，不是真机。

## 提交人要做的

1. 用报名凭证在官网提交当前 debug 或 release 包。
2. 把本文件的 Commit ID 填进表单。
3. 12/18 前用最终材料覆盖。12/19 09:00 后不能再改功能。
