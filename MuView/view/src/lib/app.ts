import {computed} from 'vue'
import {createI18n, useI18n} from "vue-i18n"
import {Box, Home, Server} from "@lucide/vue";
import {useStorage} from "@vueuse/core";
import {useEnvImporterKey} from "@view/muenv/muenv.ts";

// 这里只放「谁能用」的东西：应用信息、i18n 实例与 messages、侧边栏菜单、语言切换。
// 入口 main.ts 只负责 createApp/mount —— 组件从这里取，不要再反过来 import main.ts，
// 否则 App.vue <-> main.ts 会成环，打包分块一变就会在顶层抛「Cannot access before initialization」。

// Define App Info to MuView.
export const AppInfo = {
  appName: "MK-ServerLauncher",
  version: "VoidLand V0",
  vercode: 0,
  docLink: "https://doc.muverse.ltd/mksl-main.html",
  repoLink: "https://www.github.com/MuVerse-Project/MK-ServerLauncher",
  dev: {
    devName: "Mu_Cloud",
    email: "Mu_Cloud@outlook.de"
  }
}

export const i18n = createI18n({
  legacy: false,
  locale: '简体中文',
  fallbackLocale: 'English',
  allowComposition: true,
  messages: {
    '简体中文':{
      login: {
        title: "需要访问令牌",
        description: "请输入服务端配置的 MuViewAccessToken。验证通过后会保持登录 12 小时。",
        placeholder: "访问令牌",
        submit: "进入",
        submitting: "验证中...",
        failed: "令牌不正确,请重试",
        tooMany: "尝试次数过多,请 {seconds} 秒后再试",
        changed: "令牌已更新,请用新令牌重新登录",
        bootstrapTitle: "首次部署 · 一次性临时令牌",
        bootstrapHint: "先用这枚临时令牌登录,随后会被要求设置你自己的令牌。它只在内存里,重启即失效。",
        bootstrapCopy: "复制",
        bootstrapCopied: "已复制",
        toggleTheme: "切换深浅色",
        switchLocale: "切换语言",
      },
      setup: {
        title: "设置你自己的访问令牌",
        description: "首次部署时用临时令牌登录即可;之后更换令牌需要先验证当前令牌。",
        currentToken: "当前令牌",
        token: "新令牌(至少 10 位)",
        confirm: "再输一次",
        submit: "保存并重新登录",
        submitting: "保存中...",
        tooShort: "令牌至少 {min} 位",
        mismatch: "两次输入不一致",
        failed: "保存失败,请重试",
      },
      sidebar:{
        internal: {
          localeSelector: "语言",
          colorChanger: {
            inDark: "明亮模式",
            inLight: "暗黑模式"
          },
          logout: "退出登录",
        },
        home: "主页面",
        env: "环境管理",
        server: "服务器管理",
      },
      muPerformanceCard: {
        title: "总览",
        server: {
          title: "服务器",
          online: "正在运行的",
          stopped: "已停止的",
          total: "总量",
        },
        performance: {
          title: "性能",
          cpu: "CPU 用量",
          mem: "运行内存用量",
        },
        appInfo: {
          title: "MK-ServerLauncher 应用信息",
          coreLabel: "核心",
          versionLabel: "核心版本",
        },
      },
      muenv:{
        title: "环境",
        filterPlaceholder: "通过环境名查找...",
        importer: {
          button: "导入",
          title: "导入环境",
          name: "环境名",
          path: "路径",
          cancel: "取消",
          import: "导入",
          validator: {
            ev_name: {
              1: "必须要以字母开头",
              2: "长度需要在4~20个字符内",
            },
            ev_loc: {
              1: "不能为空",
            }
          }
        },
        deleter: {
          title: "确定？",
          description: "确定要删除这个环境？(这不会删除文件)",
          description2: "如果你想删除之后重新导入这个环境，你可以通过“导入”按键重新导入",
          cancel: "取消",
          confirm: "确认",
        },
        table: {
          title: {
            name: "环境名",
            version: "版本（提供商版本）",
          },
          page: {
            previous: "上一页",
            next: "下一页",
          },
        },
      },
      muserver:{
        title: "服务器",
        summary: "共 {total} 个服务器，运行中 {running} 个",
        refresh: "刷新",
        filterPlaceholder: "通过服务器名查找...",
        empty: "还没有服务器。点右上角「新建服务器」创建一个，或先到环境页确认 Java 环境已就绪。",
        table: {
          name: "名称",
          version: "版本",
          type: "类型",
          port: "端口",
          status: "状态",
          actions: "操作",
        },
        status: {
          creating: "创建中",
          stopped: "已停止",
          preparing: "准备中",
          running: "运行中",
          stopping: "停止中",
          restarting: "重启中",
          retrying: "异常重试",
          error: "错误",
          starting: "启动中",
        },
        creator: {
          button: "新建服务器",
          title: "新建服务器",
          msid: "服务器 ID",
          msidPlaceholder: "留空自动生成",
          name: "名称",
          namePlaceholder: "例如 survival",
          desc: "描述",
          optional: "可选",
          version: "Minecraft 版本",
          versionPlaceholder: "例如 1.21.4",
          type: "核心类型",
          env: "Java 环境",
          noType: "没有可用的核心类型",
          noEnv: "还没有可用的 Java 环境，先去环境页导入一个",
          goEnv: "去环境页",
          port: "端口",
          minMemory: "最小内存 (MB)",
          maxMemory: "最大内存 (MB)",
          jvmFlags: "JVM 参数",
          jvmFlagsPlaceholder: "可选，例如 -XX:+UseG1GC",
          loadingVersions: "正在获取版本…",
          noVersion: "该核心没有可用版本",
          versionHint: "先选核心类型",
          progressTitle: "正在创建服务器",
          progressHint: "可以关掉这个窗口，创建会在后台继续",
          background: "后台创建",
          steps: {
            validate: "参数校验",
            download: "下载核心",
            install: "写入文件",
            done: "完成",
          },
          stage: {
            accepted: "已受理，正在校验参数…",
            preparing: "正在准备目录…",
            downloading: "正在下载核心，可能要一会儿…",
            installing: "正在写入文件…",
            saving: "正在保存配置…",
            done: "创建完成",
            error: "创建失败",
          },
          hasGui: "开启原生 GUI（一般不开）",
          autoRestart: "异常退出自动重开",
          maxRestartAttempts: "重开次数上限",
          restartAttemptsRange: "重开次数不能小于 0",
          cancel: "取消",
          submit: "创建",
          submitting: "创建中...",
          failed: "创建失败，具体原因见右上角提示",
          validator: {
            name: {
              empty: "名称不能为空",
              long: "名称最多 32 个字符",
              illegal: "名称不能包含反斜杠、斜杠、冒号、星号、问号、引号、尖括号或竖线",
            },
            msid: {
              illegal: "只能用字母、数字、下划线和短横线，最长 32 位",
            },
            version: {
              empty: "请填写 Minecraft 版本",
            },
            type: {
              empty: "请选择核心类型",
            },
            env: {
              empty: "请先创建并选择一个 Java 环境",
            },
            port: {
              range: "端口必须在 1 - 65535 之间",
            },
            memory: {
              positive: "内存必须大于 0",
              order: "最小内存不能大于最大内存",
            },
            restartAttempts: {
              range: "重开次数不能小于 0",
            },
          },
        },
        rowMenu: {
          detail: "详情",
          start: "启动",
          stop: "停止",
          restart: "重启",
          forceStop: "强制关闭",
          forceStopTitle: "确认强制关闭",
          forceStopDesc: "强制关闭会直接杀掉服务端进程，正在写入的存档可能来不及落盘。确定要这样做吗？",
          forceStopConfirm: "强制关闭",
          delete: "彻底删除",
          deleteTitle2: "确认彻底删除",
          deleteDesc2: "会把服务器目录连同世界、插件一起删掉，不可恢复。确定吗？",
          cancelCreate: "取消创建",
          cancelCreateTitle: "确认取消创建",
          cancelCreateDesc: "后台部署会被停下，已经下载的文件也会一起清掉。确定吗？",
          cancelCreateConfirm: "取消创建",
          remove: "移出列表",
          removeTitle: "确认移出列表",
          removeDesc: "只从列表里拿掉，目录和存档都留着，之后可以再扫回来。",
          deleteTitle: "确认删除",
          deleteDesc: "确定要删除这个服务器吗？文件不会一并删掉，但记录会从列表里移除。",
          cancel: "取消",
          confirm: "删除",
        },
        detail: {
          back: "← 返回列表",
          version: "版本",
          port: "端口",
          type: "类型",
          env: "Java 环境",
          settings: "服务器设置",
          settingsHint: "运行中的服务器不能改设置，先停止它",
          minMemory: "最小内存 (MB)",
          maxMemory: "最大内存 (MB)",
          jvmFlags: "JVM 参数",
          hasGui: "开启原生 GUI",
          autoRestart: "异常退出自动重开",
          maxRestartAttempts: "重开次数上限",
          restartAttemptsRange: "重开次数不能小于 0",
          save: "保存设置",
          saved: "设置已保存",
          saveFailed: "保存失败",
          memoryOrder: "最小内存不能大于最大内存",
          portRange: "端口必须在 1 - 65535 之间",
          logs: "日志",
          openSettings: "打开设置",
          follow: "跟随",
          clear: "清屏",
          emptyLog: "（暂无日志）",
          creating: "正在创建服务器",
          createFailed: "创建失败",
          waitingCreate: "等待后台开始部署…",
          createSteps: "创建步骤",
          detailedSteps: "详细流水",
          stepRunning: "进行中",
          stepFailed: "已中断",
          createDone: "创建完成",
          dismiss: "收起",
          speedCalc: "计算中…",
          commandPlaceholder: "输入服务器指令，回车发送",
          send: "发送",
        },
      },
    },
    'English':{
      login: {
        title: "Access token required",
        description: "Enter the MuViewAccessToken configured on the server. The session stays valid for 12 hours.",
        placeholder: "Access token",
        submit: "Enter",
        submitting: "Verifying...",
        failed: "Invalid token, please try again",
        tooMany: "Too many failed attempts, try again in {seconds}s",
        changed: "Token updated, please sign in with the new one",
        bootstrapTitle: "First run · one-time token",
        bootstrapHint: "Sign in with this temporary token first; you will be asked to set your own token. It lives in memory only and is regenerated on restart.",
        bootstrapCopy: "Copy",
        bootstrapCopied: "Copied",
        toggleTheme: "Toggle theme",
        switchLocale: "Switch language",
      },
      setup: {
        title: "Set your own access token",
        description: "First deployment only needs the temporary token; later changes require your current token first.",
        currentToken: "Current token",
        token: "New token (min 10 chars)",
        confirm: "Repeat it",
        submit: "Save and sign in again",
        submitting: "Saving...",
        tooShort: "Token must be at least {min} characters",
        mismatch: "The two inputs do not match",
        failed: "Failed to save, please try again",
      },
      sidebar:{
        internal: {
          localeSelector: "Language",
          colorChanger: {
            inDark: "Light Mode",
            inLight: "Dark Mode"
          },
          logout: "Sign out",
        },
        home: "Home",
        env: "Environment",
        server: "Servers"
      },
      muPerformanceCard: {
        title: "Overview",
        server: {
          title: "Server",
          online: "Online",
          stopped: "Stopped",
          total: "Total",
        },
        performance: {
          title: "Performance",
          cpu: "CPU Usage",
          mem: "MEM Usage",
        },
        appInfo: {
          title: "MK-ServerLauncher APP Info",
          coreLabel: "Core",
          versionLabel: "Version",
        },
      },
      muenv:{
        title: "Environment",
        filterPlaceholder: "Filter Name...",
        importer: {
          button: "Import",
          title: "Import Environment",
          name: "Name",
          path: "Path",
          cancel: "Cancel",
          import: "Import",
          validator: {
            ev_name: {
              1: "Must be a letter at first",
              2: "Must be between 3 and 10 characters",
            },
            ev_loc: {
              1: "Do not empty",
            }
          }
        },
        deleter: {
          title: "Confirm",
          description: "Surely to Delete this Environment? \n (Not delete file)",
          description2: "If you want to re-register this Environment after delete, you can using \"Import\" on Environment Page",
          cancel: "Cancel",
          confirm: "Confirm",
        },
        table: {
          title: {
            name: "Name",
            version: "Version (Vendor)",
          },
          page: {
            previous: "Previous",
            next: "Next",
          },
        },
      },
      muserver:{
        title: "Servers",
        summary: "{total} servers, {running} running",
        refresh: "Refresh",
        filterPlaceholder: "Filter by server name...",
        empty: "No servers yet. Create one with \"New server\" in the corner, or check the Environment page first.",
        table: {
          name: "Name",
          version: "Version",
          type: "Type",
          port: "Port",
          status: "Status",
          actions: "Actions",
        },
        status: {
          creating: "Creating",
          stopped: "Stopped",
          preparing: "Preparing",
          running: "Running",
          stopping: "Stopping",
          restarting: "Restarting",
          retrying: "Retrying",
          error: "Error",
          starting: "Starting",
        },
        creator: {
          button: "New server",
          title: "New Server",
          msid: "Server ID",
          msidPlaceholder: "Leave empty to auto-generate",
          name: "Name",
          namePlaceholder: "e.g. survival",
          desc: "Description",
          optional: "Optional",
          version: "Minecraft version",
          versionPlaceholder: "e.g. 1.21.4",
          type: "Core type",
          env: "Java environment",
          noType: "No core type available",
          noEnv: "No Java environment yet. Import one on the Environment page first.",
          goEnv: "Go to Environment",
          port: "Port",
          minMemory: "Min memory (MB)",
          maxMemory: "Max memory (MB)",
          jvmFlags: "JVM flags",
          jvmFlagsPlaceholder: "Optional, e.g. -XX:+UseG1GC",
          loadingVersions: "Loading versions…",
          noVersion: "No version available for this core",
          versionHint: "Pick a core type first",
          progressTitle: "Creating server",
          progressHint: "You can close this window; creation keeps running in the background",
          background: "Run in background",
          steps: {
            validate: "Validate",
            download: "Download core",
            install: "Write files",
            done: "Done",
          },
          stage: {
            accepted: "Accepted, validating…",
            preparing: "Preparing directories…",
            downloading: "Downloading the core, this may take a while…",
            installing: "Writing files…",
            saving: "Saving config…",
            done: "Created",
            error: "Failed",
          },
          hasGui: "Enable native GUI (usually off)",
          autoRestart: "Auto-restart on crash",
          maxRestartAttempts: "Restart attempt limit",
          restartAttemptsRange: "Restart attempts cannot be negative",
          cancel: "Cancel",
          submit: "Create",
          submitting: "Creating...",
          failed: "Failed to create, see the notification in the corner",
          validator: {
            name: {
              empty: "Name must not be empty",
              long: "Name must be at most 32 characters",
              illegal: "Name must not contain backslash, slash, colon, asterisk, question mark, quote, angle brackets or pipe",
            },
            msid: {
              illegal: "Use letters, numbers, underscore or hyphen only; max 32",
            },
            version: {
              empty: "Fill in the Minecraft version",
            },
            type: {
              empty: "Select a core type",
            },
            env: {
              empty: "Create and select a Java environment first",
            },
            port: {
              range: "Port must be between 1 and 65535",
            },
            memory: {
              positive: "Memory must be greater than 0",
              order: "Min memory must not exceed max memory",
            },
            restartAttempts: {
              range: "Restart attempts cannot be negative",
            },
          },
        },
        rowMenu: {
          detail: "Details",
          start: "Start",
          stop: "Stop",
          restart: "Restart",
          forceStop: "Force stop",
          forceStopTitle: "Confirm force stop",
          forceStopDesc: "Force stop kills the server process immediately; unsaved world data may be lost. Continue?",
          forceStopConfirm: "Force stop",
          delete: "Delete permanently",
          deleteTitle2: "Confirm permanent deletion",
          deleteDesc2: "The folder is removed together with worlds and plugins. This cannot be undone.",
          cancelCreate: "Cancel creation",
          cancelCreateTitle: "Confirm cancel",
          cancelCreateDesc: "The background deployer stops and already-downloaded files are removed.",
          cancelCreateConfirm: "Cancel creation",
          remove: "Remove from list",
          removeTitle: "Confirm removal",
          removeDesc: "Only the list entry is removed; files and worlds stay on disk.",
          deleteTitle: "Confirm deletion",
          deleteDesc: "Delete this server? Its files are kept, but the record is removed from the list.",
          cancel: "Cancel",
          confirm: "Delete",
        },
        detail: {
          back: "← Back to list",
          version: "Version",
          port: "Port",
          type: "Type",
          env: "Java environment",
          settings: "Server settings",
          settingsHint: "Stop the server before changing its settings",
          minMemory: "Min memory (MB)",
          maxMemory: "Max memory (MB)",
          jvmFlags: "JVM flags",
          hasGui: "Enable native GUI",
          autoRestart: "Auto-restart on crash",
          maxRestartAttempts: "Restart attempt limit",
          restartAttemptsRange: "Restart attempts cannot be negative",
          save: "Save settings",
          saved: "Settings saved",
          saveFailed: "Failed to save",
          memoryOrder: "Min memory must not exceed max memory",
          portRange: "Port must be between 1 and 65535",
          logs: "Logs",
          openSettings: "Open settings",
          follow: "Follow",
          clear: "Clear",
          emptyLog: "(no logs yet)",
          creating: "Creating server",
          createFailed: "Creation failed",
          waitingCreate: "Waiting for the deployer to start…",
          createSteps: "Creation steps",
          detailedSteps: "Detailed log",
          stepRunning: "In progress",
          stepFailed: "Interrupted",
          createDone: "Created",
          dismiss: "Dismiss",
          speedCalc: "calculating…",
          commandPlaceholder: "Type a server command, Enter to send",
          send: "Send",
        },
      },
    },
  }
})

// Define MuSidebar Menus
export function useSidebarMenus() {
  const { t } = useI18n()

  const menus = computed(() => [
    {
      title: t('sidebar.home'),
      url: '/',
      icon: Home,
    },
    {
      title: t('sidebar.env'),
      url: '/env',
      icon: Box,
    },
    {
      title: t('sidebar.server'),
      url: '/server',
      icon: Server,
    }
  ])

  return { menus }
}

export const i18nLocale = useStorage('locale', i18n.global.locale)

export const useLocale = (locale: string) => {
  i18nLocale.value = locale
  // @ts-ignore
  i18n.global.locale.value = i18nLocale.value
  useEnvImporterKey().refreshKey()
}
