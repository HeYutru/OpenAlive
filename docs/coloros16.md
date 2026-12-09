# ColorOS 16 适配说明

分支 `dev/cos16`，基线 `Maga-King/OpenAlive@b4c3069a28e51ff6c38ee97664be8f4d6fa9262b`（2026-11-20）。本文描述当前状态；逆日变更过程见本地 `docs/coloros16-history.md`。

## 目标

在 ColorOS 16（Android 16，SDK 36）+ LSPosed Vector 上让模块真正可用：息屏（AOD）开关、息屏壁纸、锁屏/息屏衔接，以及上游已有的桌面动态效果。不变量是**不能把手机变成开机循环**——任何新打开的系统进程都必须有进程级的止损手段。

## 准入链

作用域（`app/res/values/strings.xml`）四项全开：

| 进程 | 提供的能力 |
|---|---|
| `org.aliveclean` | 模块自身 UI、场景配置、`SceneProvider` |
| `com.oplus.wallpapers` | 壁纸进程内的应用策略、字体能力、激活回执 |
| `com.android.systemui` | 息屏/锁屏衔接、通知光效、AOD 时钟 |
| `android`（system_server） | `AMBIENT_WALLPAPER` 绑定放行 |

作用域写全不等于无条件注入。`CleanHooks` 每进一个进程先过 `HookGate`：

- `persist.openalive.hookoff=1`：任何进程都不装，最高优先级；
- `persist.openalive.safemode=1`：安全模式；ColorOS 16 默认**关**；
- `persist.openalive.full=1`：永久全功能；
- `persist.openalive.full_from` / `full_until`：试验窗口，墙钟到期自动失效、不跨重启、上限 1 小时（`MAX_WINDOW=3600`）。

每个 installer 都包在 `attempt()` 内，整条路由外层再 `catch(Throwable)`：某个类在 C16 上不存在，只丢那一项功能并写一行日志，不会把 SystemUI 或 system_server 带走。

## 壁纸组件：运行时探测

`AMBIENT_WALLPAPER` 是签名级权限，普通应用拿不到；ColorOS 在绑定时会独立检查它。上游的做法是在 system_server 里把这个检查答成 GRANTED。

本分支保留同一处 Hook，但把它同时当作**探测源**：`WallpaperTarget.ambientReady()` 直接调用 `checkPermission(AMBIENT_WALLPAPER, org.aliveclean)`——与 `WallpaperManagerService` 问的同一个问题。

- 授予 → 使用 ambient 组件 `CleanWallpaper`（`wallpaper.xml`，`supportsAmbientMode=true`），锁屏与息屏配对成立；
- 未授予（作用域没勾 `android`、开了 kill switch、或框架换了落点）→ 自动退回 `CleanWallpaperSafe`（`wallpaper_nonambient.xml`），壁纸照常应用，只是没有配对。

这样选择组件的好处是 picker 不会给出一个系统马上要拒绝的组件，也不会出现"应用成功但壁纸没换"。

适配器本身按候选类探测，命中哪条记哪条：

1. `com.android.server.pm.IPackageManagerBase`（Android 13+）
2. `com.android.server.pm.PackageManagerService$IPackageManagerImpl`
3. `com.android.server.pm.PackageManagerService`

只回答两个调用方：`uid 1000`（框架自身）与模块自己的 uid（供上面的探测）；其他调用一律交回真实包管理器，避免变成全局权限绕过。

## ColorOS 16 的 SystemUI 取证

设备 `SystemUI.apk`：87,433,216 B，7 个 dex。源码里 76 个硬编码的 SystemUI 侧类名，48 个命中。衔接主干：

| 类 / 成员 | 结果 |
|---|---|
| `aod.display.SmoothTransitionController` | 存在 |
| `updateCurrentUiState` / `shouldWindowBeTransparent` | 4 / 5 处 |
| 字段 `isSupportSmoothTransition`、`gotoDozeWithOff`、`currentUiState` | 存在 |
| `keyguard.anim.OplusKeyguardAppearAnimControllerImpl` + `$PanoramicAodAppearAnimRunner` | 存在 |
| `playPanoramicRemoteAnimation` | 4 处 |
| `keyguard.ui.interactor.OplusKgdMaskInteractor`、`aod.anim.OplusAODMaskAnimController`、`keyguard.anim.OplusKgdAnimParams$PanelPanoramic` | 存在 |
| `aod.aodclock.constant.AodData` + `mAodOptionsMgr` + `isCurrentAodSwitchEnable` | 存在 |
| 场景串 `PANORAMIC_AOD` / `WORKSHOP_AOD` / `NORMAL_AOD` | 53 / 2 / 3 处 |
| `keyguard.oneshot.OneShotAnimController` / `OneShotAnimState` | 不存在（C16 移除该包） |
| `keyguard.watcher.OplusKgdImmersiveController` | 不存在（无任何 OPPO Immersive 类） |

结论：息屏衔接在 C16 上是**能用**的，此前不可用只是因为作用域没勾、壁纸走的是非 ambient 变体。两处真实缺口——沉浸背景与时钟帧交接——只影响对应功能，`ColorOsAodClock` 已把 `oneshot` 改为可选，缺类不再连累后面的 `keyguardGone` Hook。

## ColorOS 16 的 AOD provider

authority 未变：`content://com.oplus.aod.AodMachineHelperProvider`（`.proxy.` 实现，Epona RPC 壳）。

| 路由 | 结果 |
|---|---|
| `set_aod_display_open` | 可调用，返回 `apiproxy_biz_switch_status=1` |
| `set_aod_display_close` | 可调用，返回 0 |
| `set_aod_display_timing_mode` | 返回 `Result: null`（只是取值字符串） |
| `set_aod_display_panoramic_mode` / `_inspiration_mode` / `_classic_mode` | AOD 应用 dex 零命中 |

`Setting_AodState` 在 C16 退化为 0/1 开关镜像，不再是风格索引；因此 `PlatformApply` 的判断改为以 provider 自己的 `apiproxy_biz_switch_status` 为准，`Setting_AodSwitchEnable` 只作兜底。缺三条风格路由时报告带 `legacyVocabulary`，Toast 说明"显示方式由系统界面决定"，不再断言"没有全景"（SystemUI 侧 `PANORAMIC_AOD` 仍在）。

## 风险与退路

- SystemUI 注入失败的表现是系统界面反复重启，不是黑砖。停手三条：安全模式开关、`su -c setprop persist.openalive.hookoff 1`、LSPosed 管理器取消作用域。
- system_server 只有 `checkPermission` 一处 Hook，与 SystemUI 的注入互不依赖。
- 诊断：`su -c setprop persist.openalive.trace 1`，重启后看 logcat 的 `AliveClean:` 行。应能看到 `ambient permission adapter on <class>`、`platform hooks v26 loaded in com.android.systemui`；失败项会由 `attempt()` 或 `ColorOsBridge.failure()` 点名。

## 静态门禁

`python3 tools/check_cos16_gate.py` → `COS16_GATE_OK checks=12`：kill switch 先于安装、SystemUI/system_server 分支必须过 `HookGate`、未验证厂商硬失败、作用域必须含四个进程、试验窗口不跨重启且 ≤1 小时、壁纸组件必须由运行时探测决定、ambient 适配器必须按候选类探测且只答两个 uid。

## 仍未验证

- 真机上的实际衔接动画、通知光效、AOD 时钟表现（类与方法存在，不等于签名与调用约定完全一致）。
- 后台白名单（`power_control_add_white_list`）、冻帧（`oplus_freeze`）、动作权限（`direction_sensors`）三项在 C16 上的可用性。
- 投屏/多屏场景下的壁纸端表现。
