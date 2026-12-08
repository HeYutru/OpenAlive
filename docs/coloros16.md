# ColorOS 16 适配说明

## 基线

| 项 | 值 |
|---|---|
| 上游仓库 | https://github.com/Maga-King/OpenAlive |
| 基线 commit | `b4c3069`（Adapt panoramic sleep handoff listener lookup across ColorOS 17.0.1） |
| 工作分支 | `dev/cos16` |
| 目标机型 | ColorOS 16 / Android 16（SDK 36）+ LSPosed Vector |

## 一、准入判定（`HookGate`）

四个持久属性，全部不依赖 Context，在 `handleLoadPackage` 第一行即可求值：

| 属性 | 含义 |
|---|---|
| `persist.openalive.hookoff` | 紧急开关，1 = 任何进程都不装 Hook |
| `persist.openalive.safemode` | 安全模式；ColorOS 16 上**默认关**（2026-12-08 起） |
| `persist.openalive.full` | 1 = 永久全功能，无到期保护 |
| `persist.openalive.full_from` / `full_until` | 限时试验窗口（起点 / 截止，epoch 秒） |

判定式为 `!hookOff() && !safeMode() && (!unverifiedVendor() || fullMode())`。`windowActive()` 需同时满足：未到期、有起点、跨度 ≤ 1 小时、起点不早于本次开机时刻（`now - SystemClock.elapsedRealtime()`）。第 4 条保证**窗口不跨重启**，断电/崩溃重启后开机一律安全模式。

`BuildKind.unverifiedVendor()` 在 2026-12-08 之后**不再包含 ColorOS 16**，只有“ROM 版本读不出 + SDK 36”才默认门禁。代价是失去自动回退，退路变为三条手动路径：应用内安全模式开关、`setprop persist.openalive.hookoff 1`、LSPosed 管理器取消作用域。

## 二、作用域与壁纸组件

- 默认作用域：`org.aliveclean` + `com.oplus.wallpapers`，不含 `android` / `com.android.systemui`。
- 因为 `IPackageManagerBase.checkPermission` 的 `AMBIENT_WALLPAPER` 放行不会发生（签名级权限，上游靠 system_server Hook 绕过），C16 必须使用非 ambient 壁纸组件 `CleanWallpaperSafe`（`wallpaper_nonambient.xml`，`supportsAmbientMode="false"`）。用 ambient 组件会被 ColorOS 静默拒绝绑定：预览显示“应用成功”，壁纸其实没换。
- `WallpaperTarget.of()` 负责选路：ColorOS 16 在非全功能模式下固定用 `CleanWallpaperSafe`，全功能模式才切回 `CleanWallpaper`。

## 三、崩溃隔离

上游每个 installer 都是裸 `findAndHookMethod`，目标方法缺失时异常会从 `handleLoadPackage` 抛出，导致该进程每次启动都崩——这是最典型的开机循环成因。现在：

- 每个 installer 包进 `attempt(label, ...)`，单个入口点缺失只丢对应功能并写 `AliveClean: <label> unavailable on this build: ...`；
- `handleLoadPackage` 外层再包一层 `catch(Throwable)`，任何漏网异常只写一行 `AliveClean: load aborted in <pkg>`；
- `checkPermission` 适配器只回答 `Binder.getCallingUid() == Process.SYSTEM_UID` 的调用，其余记录一次后交给真实 PackageManager。

## 四、ColorOS 16 息屏（AOD）接口实测（2026-12-08）

模块原本通过 `content://com.oplus.aod.AodMachineHelperProvider` 调 ColorOS 17 的三条路由，真机上全部返回 `Result: null`。排查结论：**接口词表换代**。

### provider 仍在

```
[com.oplus.aod.AodMachineHelperProvider]:
  Provider{38794b0 com.oplus.aod/.proxy.AodMachineHelperProvider}
```

authority 名与模块常量一致，无需修改。同包另有 `AodSettingProvider`、`AodDynamicClassicsProvider`、`AodDynamicProvider` 与 `com.oplus.epona.internal.EponaProvider`（`.proxy.` 前缀说明这是 Epona RPC 代理壳）。

### dex 字符串核对

对设备导出的 `com.oplus.aod`（41,241,384 B，单 `classes.dex` 6,568,684 B，全量扫描）：

| 字符串 | 是否存在 |
|---|---|
| `set_aod_display_open` / `_close` | ✅ 可调用路由 |
| `set_aod_display_always_mode` / `_timing_mode` / `_energy_saving_mode` | ✅ 存在，但是取值字符串，**调用返回 null** |
| `set_aod_display_panoramic_mode` / `_inspiration_mode` / `_classic_mode` | ❌ 零命中 |
| `get_aod_display_*` | ❌ 零命中（无查询路由） |
| `apiproxy_biz_code` | ✅ 存在，但 C16 开关调用不返回该字段 |

`aod_display_mode`、`aod_display_text`、`aod_display_style_horizontal/_vertical` 是设置卡片的键名；`panoramic_aod_support` 只是特性开关；`ClassicsActivity`、`InspirationAod` 属应用内部 UI。

### 调用实测

```bash
su -c content call --uri content://com.oplus.aod.AodMachineHelperProvider --method set_aod_display_open
su -c content call --uri content://com.oplus.aod.AodMachineHelperProvider --method set_aod_display_close
su -c content call --uri content://com.oplus.aod.AodMachineHelperProvider --method set_aod_display_timing_mode
su -c settings get secure Setting_AodState
su -c settings get secure Setting_AodSwitchEnable
```

| 方法 | 返回 | 含义 |
|---|---|---|
| `set_aod_display_open` | `Bundle{apiproxy_biz_switch_status=1, switch_status_new=true, apiproxy_biz_switch_open_api=open_screen_off_display_switch, ...}` | 开成功 |
| `set_aod_display_close` | `Bundle{apiproxy_biz_switch_status=0, switch_status_new=false, ...}` | 关成功 |
| `set_aod_display_timing_mode` | `Result: null` | 不可调用 |

返回体中的 `apiproxy_biz_jump_data` 指向 `com.oplus.aod.ACTION_AOD_HOME_ACTIVITY`，说明这套接口本用于系统设置的息屏卡片，显示时长只能在该界面修改。

### `Setting_AodState` 语义变化

C15 及以前它是 0/1/2 的风格索引（经典/灵感/全景）。C16 实测：`set_aod_display_open` 后 `Setting_AodState=1`、`Setting_AodSwitchEnable=1`，与 `switch_status=1` 一致，只在 0/1 之间变化——已退化为开关镜像。

因此 `PlatformApply` 原有的 `if(after!=target||on!=1)`（`target` 可能为 2）在 C16 上永不成立，必须走回退分支。

### 代码决策

`PlatformApply` 分两条路：

1. 先按 C17 方法名调用，返回 `null` 即进入 C16 分支；
2. C16 分支只发 `set_aod_display_open`，**不碰显示时长**（`always_mode` 会让 AOD 常亮，明显费电），成功判据以 provider 返回的 `apiproxy_biz_switch_status==1` 为准，`Setting_AodSwitchEnable` 仅作兜底；
3. 报告带 `"legacyVocabulary":true`，`RootBridge` 据此把 Toast 改为“已开启息屏显示（本系统没有全景息屏，显示方式保持不变）”。

### C16 能力边界

| 能力 | C16 | 依据 |
|---|---|---|
| 开 / 关 AOD | ✅ | `set_aod_display_open` / `_close` 均返回 `switch_status` |
| 全景 / 灵感 / 经典 风格切换 | ❌ | dex 零命中；`Setting_AodState` 已退化为开关镜像 |
| 显示时长（全天 / 定时 / 节能） | ⚠️ 仅系统界面可改 | 三个 mode 名调不动，入口为 `ACTION_AOD_HOME_ACTIVITY` |

## 五、首页状态灯

`ModuleActivation.announce()` 原本只在 SystemUI 进程注册，C16 不注入 systemui 时链路走不通、灯永远不亮。现在由 `WallpaperActivationHook` 在 `com.oplus.wallpapers` 进程补发同一张回执，`NativeClockStatusProvider` 的 `hookAnnounce` 接受该包名。前提是作用域勾了 `com.oplus.wallpapers`；只勾模块自身时灯显示未注入，这是真实状态。

## 六、仍未验证

- SystemUI 侧 20 余个 `com.oplus.systemui.*` 私有类的签名漂移未逐条核对，需要 C16 的 `SystemUI.apk`。缺方法时只会丢功能（已由 `attempt()` 隔离），不会带崩进程。
- 投屏 / 多屏场景没有主动检测，理论上存在壁纸端黑屏或撕裂的可能。
- 16 KB 页对齐已实测：三个 `.so` 的 ELF `LOAD` 对齐均为 `0x4000`，`zipalign -c -P 16 -v 4` 校验通过。
