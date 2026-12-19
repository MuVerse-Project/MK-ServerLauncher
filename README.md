<h3 style="font-size: 24px" align="center">系列 III · 第二幕</h3>
<h1 style="font-size: 32px; font-weight: bold" align="center">WIP - MK-ServerLauncher</h1>

<p align="center">The MultiPlatform Application to Manage your Minecraft Dedicated Servers</p>
<p align="center">一个用于管理 Minecraft 服务端的多平台应用</p>


<div align="center">
<img alt="Static Badge" src="https://img.shields.io/badge/Version-VoidLand%20V0%20Beta.1-gray?style=flat&labelColor=gray">
</div><br/>

<div align="center">
<img alt="Static Badge" src="https://img.shields.io/badge/Kotlin-2.2.0-gray?style=flat&logo=kotlin&logoColor=white&labelColor=purple">
</div><br/>

<div align="center">
<img alt="Static Badge" src="https://img.shields.io/badge/Ktor-3.4.0-gray?style=flat&logo=ktor&logoColor=white&labelColor=purple">
<img alt="Static Badge" src="https://img.shields.io/badge/Vue-V3-gray?style=flat&logo=vue.js&logoColor=white&labelColor=darkgreen">
<img alt="Static Badge" src="https://img.shields.io/badge/TailwindCSS-V4-gray?style=flat&logo=tailwindcss&logoColor=white&labelColor=blue">
<img alt="Static Badge" src="https://img.shields.io/badge/ShadcnVue-V2-gray?style=flat&logo=shadcnui&logoColor=white&labelColor=black">
</div><br/>

---

<div align="center">
<a href="https://mucloudofficial.github.io/MuCloudProjectDoc/mksl-main.html">&gt;&gt;&gt; 项目文档（制作中版本） &lt;&lt;&lt;</a>
</div>

---

## 关于该项目即将做出的更改 | Upcoming updates about Project
- [MP_MKSL_F1](https://github.com/MuCloudOfficial/MK-ServerLauncher/tree/MP_MKSL_F1): 可通过导入 ModPack(MCBBS, Modrinch, Curseforge) 的方式安装服务器

---

## 关于该项目的后续路线 | About Project  
基于当前的开发进度 ~其实是我脑死了~   
MK-ServerLauncher 项目将只专注于基于 Ktor 的全平台实现，且仅对于 Minecraft Dedicated Server 进行开发  
DPE（桌面版本）项目可以移步至 [MK-ServerLauncherDesktop](https://github.com/MuVerse-Project/MK-ServerLauncherDesktop) 项目  
GPE（通用化版本）项目请期待 MK-ServerLauncherPro 项目  

---

## 下载与运行 | Download & Run

当前版本：**VoidLand V0 Beta.1**

从 [Releases](https://github.com/MuVerse-Project/MK-ServerLauncher/releases) 下载：

- `MuView-shadow-VoidLand_V0_Beta.1.zip`：**单个 fat jar**，解压后 `java -jar` 直接跑（**推荐**）
- `MuView-VoidLand_V0_Beta.1.zip`：application 发行包，`lib/` 下是散装依赖 jar + `bin/` 启动脚本，适合调试或单独换依赖

运行需要 Java 21 及以上。用 shadow 包时：`java -jar MK-ServerLauncher-VoidLand_V0_Beta.1.jar`；
首次启动会在应用目录生成 `MK-ServerLauncher.yml`，访问 `http://127.0.0.1:20038` 打开 WebUI。

---

## 更新日志 | ChangeLog

### VoidLand V0 Beta.1

首个 Beta 版本，主线功能已可用：

- **服务器管理**：添加、部署、导入、删除、查看服务器，列表与详情页完整
- **生命周期**：启动 / 停止 / 重启 / 强制关闭，实时日志（着色、自动滚底、跟随开关、清屏）
- **服务器设置**：端口、Java 环境、内存、JVM 参数、GUI 开关，仅停止状态可改
- **核心与版本**：Vanilla / Paper / Folia / Leaves 等核心的类型与可用版本在线获取，缓存 5 分钟
- **创建流程**：后台部署，进度、下载速度、剩余时间逐步上报，支持取消
- **访问令牌**：整站 Bearer 令牌鉴权，首次部署生成一次性令牌，登录后强制设置自己的令牌
- **配置跟随应用目录**：`MK-ServerLauncher.yml` 解析顺序 `-Dmksl.home` → `MKSL_HOME` → 发行态 jar 目录 → 开发态工作目录
- **多语言**：MuView 前端接入 vue-i18n，中英文可切换
- **前端**：Vue3 + TailwindCSS v4 + Shadcn/Vue，整体重做为控制台式界面

完整更新记录见 [MuView ChangeLog](MuView/view/CHANGELOG.MD)。
