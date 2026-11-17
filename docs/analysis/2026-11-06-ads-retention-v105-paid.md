# 广告与留存分析：1.0.5 非自然量

查询日期：2026-11-06。数据源：数数项目 `AI Clean & Phone Storage_RIAA`（项目 665）。本文件只记录符合最新版本与非自然量条件的结果；数据验证与 SQL 持续补充。

## 口径与限制

- 最近完整日期内观测到的最新版本为 `1.0.5`；以事件属性 `#app_version` 筛选。已核实一份 GitHub Actions 的 1.0.5 Google AAB 与当前提交一致，其依赖元数据含 Bill `support_risk_1.0.14`；但版本名本身不能证明 Google Play 实际分发和数数事件一定来自这份产物，源码解释仍以此为待验证前提。构建溯源见下文。
- 非自然量按数数用户当前 `user_ad_network` 归因属性筛选。该字段来自 Adjust，可能晚于首次启动更新，且只保存前 10 个字符。最近完整日中 1.0.5 的已确认真实非自然流量来源为 `Google Ads`，以下结果限定该来源；空值、自然量和测试来源不纳入。当前用户属性不是事件发生时的历史归因快照。
- 以数数用户表 `#active_time` 所在日期构建新增 cohort，事件使用查询页面的当地时间；分析时仅计算已完整经过的自然日。
- 页面显示“当地时间”不足以证明用户 `#active_time`、事件 `#event_time`、`$part_date` 分区采用相同自然日及跨午夜规则。现有 SQL 假设它们一致，需在获得授权后抽样验证；不一致可能影响 cohort、次留/七留和事件关联。
- 留存使用次日或第七日发生 `app_launch` 的人数，人数按 `#user_id` 去重；与采用任意事件或其他时区的数数默认口径可能不同。
- 不同广告类型、位置与同一用户的事件可能重叠，不应简单相加；开屏改道失败不代表最终没有广告曝光。
- 业务埋点经异步队列发送，广告 SDK 埋点走独立上报链；观察到的事件时间不一定等于实际交互触发时间，也可能跨两条链发生错序。页面曝光只在 Activity 达到前台 RESUMED 时记录。
- 查询页面的结果表为滚动视图。本文记录了已核对的完整汇总结果和个体关键路径；`20261106_093632_50466_wvhj2` 的 21 行中尚有两行未核对，用户事件的长明细和通知按日 70 行并未逐行复制。SQL 和查询 ID 已留存以便复查，不能声称这些原始明细已全部备份。

## 当前结论和排查优先级

1. **先排查引导到首页的缺口与耗时。** 135 名点击 Start Clean 的用户，27 人当天未记录点击后的首页曝光，其中 23 人当天记录该位置广告曝光；关联是按用户/天而非同一业务 session。107 人的首个点击→首个首页事件时钟差中位数 27 秒、P90 432 秒；长尾可能包含后台、重进和事件延迟，不能全部归给广告。业务代码确实在插屏回调、前台和焦点满足后进入首页。建议为入口、SDK 前跳过、广告回调、恢复导航、后台取消补同一启动流程 ID 和单调时钟，并按条件做体验实验。
2. **修正首页数值的可信度。** 69 个同日可比用户中 61 人首页展示量大于后续首次扫描量，42 人扫描值非零时展示至少为两倍；首页中位数 495.9 MB，扫描中位数 15.2 MB。代码明确买量首页为随机虚拟值，个体也实际出现 615.4 MB 对约 20.0 MB 的差距。优先评估改为真实数据或明确的待扫描状态，并以实验检验对转化和留存的影响，不预先宣称因果。
3. **区分广告触达与总量。** 同一批新增用户首日至少一次广告曝光为 206/222（92.8%）；11-05 的当日启动用户覆盖为 70/105（66.7%），曝光事件 392 次。较小日活和 D7 会限制绝对展示量；实际收益、平台展示和渠道目标需要与广告平台对账。11-05 有 23 位无曝光用户触发 splash 位，12 位没有任一 SDK 广告位事件；原因不能从用户汇总直接确定。
4. **修正广告埋点口径并核验缺终态。** 4 日 cohort 的开屏 406 次失败含 378 次高价转插屏；把它算成整次广告失败会夸大损失。`native_scanning` 的 81 次 `timeout_no_terminal|auto_compensate` 是 12 秒没收到终态的 SDK 补报，不是平台明确的加载超时。开屏在竞价或倒计时期间取消、`onLoaded` 抛取消异常时可能缺少终态；平台曝光事件还可能依赖收益回调。当前只确认代码允许这些情况，尚未按 session 量化线上占比。
5. **保留与广告无关的留存假设。** 10-25–10-29 成熟 1.0.5 买量 cohort 中，按限定版本的 `app_launch` 算 D7 为 24/468（5.1%），D1 为 96/468（20.5%）。11-01–11-04 cohort 中不同首日曝光次数的 D1 约 20.6%–25.6%，样本小且行为混杂，不支持“广告越多导致/提高留存”的结论。应按国家、素材、设备及时间分层，并用随机实验验证首屏体验。
6. **审计通知频率与事件定义。** 样本四天有 3,047 次 resident 类型 Show，它包括同一常驻通知刷新，不是独立通知次数或真实目视曝光。还需要核查用户层频率分布、触发源、实际 notify 和功耗；不能把该个体推及全部用户或直接归因留存。

### Start Clean：风控与广告位开关能量化到什么程度

以下是对既有 11-01–11-04、1.0.5 且当前归因 Google Ads 的 222 名新增用户首日查询结果的重新整理，**没有新增线上查询**：135 人完成引导后记录 Start Clean 点击；以各类首条事件的时间顺序匹配，128 人的该位置首个 `ad_position` 不早于点击，109 人的该位置首个 `ad_impression` 不早于点击。当天 `new_user_start_clean / Interstitial` 还记录了 10 条 `ad_show_fail`，但保存的结果没有细分这 10 条的 reason 或去重人数。135 与 128 相差 7 人仅是该首事件算法未匹配的差额；如果首条位置事件早于点击而后续又有事件，也可能落入未匹配，不能将其直接算成 slot 拦截人数。业务流程持久化失败、前后台、风控、埋点时序等也可能影响匹配。

同一 cohort 中，`splash / Splash` 的 `risk_restricted` 为 21 条事件、17 名去重用户（占 222 人的 7.7%）；它属于启动位置，不等于 `new_user_start_clean` 的风险拦截数，也不证明这 17 人当天没有其他广告曝光。11-05 的 105 名启动用户中，35 人当天没有任意曝光，其中 1 人当天有任意位置的 `risk_restricted`；这是重叠用户数，不能认定该事件是其唯一原因，也不能由此推断全部风控损失。

源码中，`risk_restricted` 可在最终没有可用平台时作为汇总原因：只要至少一个配置启用的平台受风控限制即可使用该 reason，其他平台也可能因缺配置、未初始化或频控不可用。`Ad_Block_*` 是设备风险信号/策略事件，按进程和风险维度受去重约束，不等于逐次广告拦截量。广告位关闭由 [AdExt](../../app/src/main/java/com/example/aicleanphonestorage/app/ad/AdExt.kt) 在调用 Bill 前检查并返回，没有单独的 slot 拦截埋点。因此，当前证据**不能判断 Start Clean 位究竟有多少次被风控或 slot 关闭阻断，也不能据此评价这两者造成的整体损失是否严重**。

#### 风控拒绝事件口径（源码核查，未新增线上查询）

- 设备风险信号对应 `Ad_Block_VPN`、`Ad_Block_DNS`、`Ad_Block_IP`、`Ad_Block_Simulator`、`Ad_Block_ADB`、`Ad_Block_SIM`、`Ad_Block_No_GP`、`Ad_Block_Sys_9_Low`、`Ad_Block_Play`。应用显式附加 `scope=admob` 或 `scope=all`，不附加 `position`；仅在首次检测成功、限制策略同步成功并最终生效后尝试上报，同一进程、同一信号最多尝试一次，上报失败不重试。命中信号但配置为放行、检测失败或超时等情况不会产生这类策略生效事件。见 [DeviceRiskTelemetry](../../app/src/main/java/com/example/aicleanphonestorage/app/risk/DeviceRiskTelemetry.kt) 和 [DeviceRiskPolicyBridge](../../app/src/main/java/com/example/aicleanphonestorage/app/risk/DeviceRiskPolicyBridge.kt)。
- 远端响应的 `decision=reject` 不会被应用单独映射为 `Ad_Block_Play`；PLAY 信号需要 SDK 远端异常标志、空 deviceId 以及有效响应等条件，且还需要限制策略生效。SDK 回调事件另由应用转发，不能仅根据上述映射断言远端 reject 是否有其自带事件。见 [DeviceRiskResultMapper](../../app/src/main/java/com/example/aicleanphonestorage/app/risk/DeviceRiskResultMapper.kt)。
- 历史 localDebug 1.0.4 真机记录中，一次服务端返回 `decision=reject` 时观察到 `XM_Upload_PlayIntegrity_Result` 和 `XM_Get_Detection_Result`，未观察到 `Ad_Block_*`；见 [历史验证记录](../verification/device-risk-local-2026-10-15/README.md)。这是不同版本和渠道的单次验证，不能代表 1.0.5 买量用户的实际数量或事件字段。
- ad-risk 行为风控触及阈值时上报 `Ad_Behavior_Restricted`，业务参数为 `ad_type`、`reason`，没有 `position`；观察模式也会报但不执行限制，执行模式才实际限制。限制期内每次被拒不会重复上报该事件；插屏点击达到强关阈值上报 `Ad_Behavior_ForceClose`，该分支不再上报 `Ad_Behavior_Restricted`。依据广告 SDK 源码 commit `48a427d` 的 `risk/AdRisk.kt` 和 `AdRiskReporter.kt`，实际远程模式未由本次线上查询验证。
- 当广告请求进入 Bill 且最终无可用平台，`ad_show_fail / risk_restricted` 可能标记风控参与了平台不可用，可按 `position` 分析；具体一次拦截未必产生此事件，也不能把它直接等同于某种设备风险信号或行为风控事件。统计前应统一筛选 1.0.5 和已确认买量人群，风险事件本身不能直接按 `position` 过滤。

### 2026-11-06 源码续查：两个关键的待验证机制

**插屏结束后可能再请求开屏。** 当前项目声明的 Bill `support_risk_1.0.14` 源码中，`showInterstitialAdInternal` 等到平台插屏流程返回后，若 `app_open_after_interstitial` 策略条件命中，会再调用一次 `showAppOpenAd`，沿用原业务 `position`、关闭与插屏竞争，最后才返回插屏结果和业务回调。见 [Bill 1.0.14 插屏后流程](https://github.com/toukaRemax/remax_sdk/blob/48a427d/bill/src/main/java/com/android/common/bill/ads/ext/AdShowExt.kt#L543-L553) 及 [策略判断](https://github.com/toukaRemax/remax_sdk/blob/48a427d/bill/src/main/java/com/android/common/bill/ads/ext/AdShowExt.kt#L1571-L1582)。模型中的默认数值为 2，但配置可被覆盖，**尚未验证线上实际值**。因此 `new_user_start_clean`、`scan_complete_*` 等业务位置不仅可能记录 `Interstitial`，也可能记录后续 `Splash`；插屏 `ad_close` 本身不代表业务立即可导航。底层展示调用返回失败且未在前置检查阶段提前返回时，末尾仍会检查该策略；实际是否再请求开屏取决于策略和展示计数。

**同一首页的退出插屏可能占住清理导航队列。** `HomeExitAdCoordinator` 与 `CleanupEntryCoordinator` 虽有各自的 `InterstitialActions`，但通过 `ViewModelProvider(activity)` 共用 `InterstitialActionState`；退出广告 pending 时，扫描进入 Ready 后会等待 `ads.busy` 释放才能消费结果并发起扫描完成广告和打开清理页。见 [InterstitialActions](../../app/src/main/java/com/example/aicleanphonestorage/app/ad/InterstitialActions.kt)、[HomeExitAdCoordinator](../../app/src/main/java/com/example/aicleanphonestorage/app/ad/HomeExitAdCoordinator.kt) 和 [CleanupEntryCoordinator](../../app/src/main/java/com/example/aicleanphonestorage/feature/filecleaner/ui/CleanupEntryCoordinator.kt)。仓库中 [VideoReentryDeviceTest](../../app/src/androidTest/java/com/example/aicleanphonestorage/VideoReentryDeviceTest.kt) 明确覆盖退出广告未回调期间 Ready 等待、回调后继续的设计；这里只阅读测试，未运行设备回归。

**2026-11-06 localDebug JVM 定向验证：**运行 `GITHUB_ACTIONS=false ./gradlew :app:testLocalDebugUnitTest`，只筛选 `InterstitialActionStateTest`、`LoadingAdRequestTest` 和 `StartupOfflineTest`，结果 `BUILD SUCCESSFUL`，共 14 项通过、0 失败、0 跳过。测试覆盖待处理动作独占、有效/重复/过期回调、关闭已有加载框的释放以及虚拟协程时钟下的离线计时。它们使用模拟状态/回调，**不验证真实 Bill SDK 是否卡住、第三方加载是否回调、Activity 间真实 UI 或线上样本**；上面的 `VideoReentryDeviceTest` 未执行，也未在设备上安装测试包。本次只执行 localDebug，未本机编译、打包或安装 Google 渠道。

其中 `StartupOfflineTest.unknownConnectivityNeverReplacesSdkCallback` 在**虚拟时钟**推进 60 秒后，验证网络状态为 `UNKNOWN` 时不会触发离线退出，且没有 SDK 结果时启动状态仍未 ready；`loadedAdAndNormalCallbackAreNotInterruptedByOfflineTimer` 验证广告已调用 loaded 后离线计时不会推进导航。它们确认这两个状态分支不是 3 秒的全流程兜底，但不是线上等待 60 秒的实测，也不代表所有无网络或无回调都会发生。

```bash
GITHUB_ACTIONS=false ./gradlew :app:testLocalDebugUnitTest \
  --tests 'com.example.aicleanphonestorage.app.ad.InterstitialActionStateTest' \
  --tests 'com.example.aicleanphonestorage.app.ad.LoadingAdRequestTest' \
  --tests 'com.example.aicleanphonestorage.feature.startup.StartupOfflineTest' \
  --console=plain --max-workers=2
```

个体样本在 12:18:55 有 `back_home_malware` 的 `ad_position`，12:34:11 出现同位置 `ad_show_interrupted`；中间多次垃圾扫描出结果但未记录清理页，时间上与共享队列等待相符。**现有查询没有验证两事件的 `session_id` 或 pending 状态，不能认定它们属于同一次请求，更不能证明 15 分钟广告一直可见或这就是根因。** 获得访问后应按用户、session、活动生命周期与广告回调检查，并增加单调时钟的 pending 创建/释放/等待原因埋点。

SDK 还有一条条件性长等待路径：插屏竞价把无缓存/无法读取价格的平台按 0 加入候选，0 价并列时可能选到无缓存的平台；展示阶段会再次请求平台，例如 [AdMob 插屏重新加载](https://github.com/toukaRemax/remax_sdk/blob/48a427d/bill/src/main/java/com/android/common/bill/ads/admob/AdmobInterstitialAdController.kt#L179-L188) 直接等待平台回调，该段没有独立的协程超时。Pangle 控制器虽然声明 7 秒常量，但该版本文件中此常量未被加载路径使用。若平台最终不回调，请求可能保持挂起，直到协程因生命周期结束、用户关闭可用的加载框等原因被取消；第三方 SDK 本身是否提供其他超时、线上是否命中均未验证。7 秒仅是竞价预加载等待门槛，之后取消并等待子任务、展示阶段重新加载、插屏后追加开屏都可使总耗时更长；不可当作端到端硬上限。

### 1.0.5 云端构建溯源

对 [GitHub Actions 运行 #13](https://github.com/Hoole1997/AICleanPhoneStorage/actions/runs/39929925560) 及其已保存的云端产物做只读核查：该运行于 2026-10-23 成功完成签名 Google AAB 构建、签名验证和 artifact 上传；其 `headSha`、产物 `build-info.json` 与 AAB 内嵌 Git revision 均为 `b9d7147103283b9323ffd75888f2e61c526624bd`，和当前工作区 HEAD 一致。产物声明版本 `1.0.5`、versionCode `6`；AAB 内嵌依赖元数据可见 `bill:support_risk_1.0.14`、`core:1.0.15`、`ad-risk:1.0.8`。已有 AAB 的 SHA-256 为 `cc66a63cba29cc0aa20cafb61e2828717af3ff74e0945eb56dce45cdc8b1d49a`，与随 artifact 保存的 `SHA256SUMS` 一致。

这些证据增强了“该云端构建对应本次源码分析”的可信度，但**尚未证明 Google Play 已实际发布此 AAB，也不能仅凭数数事件的 versionName 证明用户安装了该产物**；依赖元数据检查亦非逐行字节码核对。本次仅检查已有云端产物和元数据，没有在本机编译、打包或安装 Google 渠道。

### 新版 Bill 风险分支与现用版本对照

对照已拉取的风险分支 `support_risk_1.0.16`（提交 `18472da`）与项目声明的 `support_risk_1.0.14`（`48a427d`）：新版仍保留开屏/插屏并行竞价、插屏严格高价时先上报开屏改道失败、插屏结束后可能追加同 position 的开屏，以及竞价预加载约 7 秒的等待机制。展示阶段的 AdMob 二次加载仍等待平台回调；Pangle 插屏中的 7 秒常量仍未在该文件的加载路径使用，尚未看到覆盖整个展示流程的新总超时。

新版增加 AdMob 多广告单元候选/缓存管理：多单元模式下没有可用候选的 AdMob 不会被选中，胜出后会锁定对应对象；但单单元 AdMob 和其他平台仍可能以 0 价格、无缓存参与，不能推广为所有平台都已排除无缓存胜出。新版的可选 `onAdOpened` 是宿主回调，不自动新增数数曝光事件，回调数据也不直接携带业务 position/session；现有 AdMob 插屏 `ad_impression` 仍依赖收益回调。因此**不能仅凭升级版本推断长等待、曝光漏计或跨 session 关联问题已经解决**。以上为静态源码对照，线上配置、第三方平台内部超时和实际影响尚未验证。

### `ad_bid_win.cpm` 的价格单位不能直接当平台报表 eCPM

Bill 1.0.14 的 [插屏竞价](https://github.com/toukaRemax/remax_sdk/blob/48a427d/bill/src/main/java/com/android/common/bill/ads/bidding/InterstitialBiddingManager.kt#L235-L298) 从不同 SDK 对象取候选数值：AdMob/GAM 通过反射读取 `AdValue.valueMicros / 1,000,000`，Pangle 取 `winEcpm.revenue`，TopOn 取 `publisherRevenue`，MAX 取 `revenue`；缺失时按 0。Bill 直接比较这些 Double，并把胜出数值以八位小数字符串写进 [ad_bid_win.cpm](https://github.com/toukaRemax/remax_sdk/blob/48a427d/bill/src/main/java/com/android/common/bill/ads/bidding/BiddingTracker.kt#L38-L51)，该事件没有同时传币种。字段名虽然叫 `cpm`，此处没有根据实际展示次数计算每千次收益，也没有看到统一币种换算。

[Google 官方 GMA Next-Gen 说明](https://developers.google.com/admob/android/next-gen/impression-level-ad-revenue) 将公开 `onAdPaid` 中 `AdValue.valueMicros` 定义为单次曝光收益的微单位。**这不能直接证明 Bill 反射取得的内部值与公开回调完全同义**；各平台缓存接口的单位、币种和价格精度也需要逐一核实。举例来说，若某数值经平台验证确为每次曝光 0.005 美元，其按千次换算为 5 美元；但目前不能据此认定任何线上 `cpm` 值一定应乘 1,000，或断言当前跨平台比价已经错误。应先对照同一广告的竞价值、平台币种/单位及实际收益回调，再判断比较和上报是否需要统一。这里的“插屏价更高”准确说是 Bill 内部所取数值更高，不自动证明真实最终收益更高。

#### TopOn/ThinkUp 候选的进一步单位证据

已核查的 1.0.5 云端 AAB 依赖元数据包含 `com.thinkup.sdk:core-tpn:6.6.40`。对本机缓存的同版本 AAR 进行只读字节码检查，发现 `TUAdInfo` 的一个具体实现 `com.thinkup.core.common.o.dq` 中，`getEcpm()` 返回 eCPM 字段，`getPublisherRevenue()` 返回单独的收益字段；已检查的缓存列表构造和一个设置路径在赋值时将收益设为 eCPM / 1,000。Bill 1.0.14 对 TopOn 缓存候选取的是无参 `publisherRevenue`，并将该数值原样写入 `ad_bid_win.cpm`。因此，**若运行时使用该实现且取值时仍保持上述赋值关系**，将该候选单次展示预估收益换算为对应的每千次 eCPM 要乘 1,000。该类也有只更新 eCPM 字段的私有路径，尚未证明所有运行时分支都保持同步，不能将关系推广到所有实例或时刻。

[TopOn 官方回调说明](https://help.toponad.net/docs/Callback-Information-cAVk) 将 eCPM 与单次展示预估收益区分，并说明可能使用 CNY 或 USD；Bill 比较时没有读取币种进行汇率统一。只有当参与比较的币种或价格单位实际不一致时才会影响排序；目前并未取得对应线上广告候选和币种，不能断言跨平台排序已经错误。也不能把该实现路径的 1,000 倍关系套用到 Google 反射值、Pangle 或全部其他 SDK 分支。

复核方式：从 `core-tpn:6.6.40` 的 AAR 只读提取 `libs/thinkup_core.jar` 到临时目录，以 `javap -c -p` 检查 `com.thinkup.core.common.o.dq` 的 getter 和字段赋值；上述元数据来自已保存的云端构建，没有在本机编译或安装 Google 渠道。

#### 为什么 `higher_ecpm` 也可能出现在开屏价格未知时

1.0.14 的 [开屏竞价](https://github.com/toukaRemax/remax_sdk/blob/48a427d/bill/src/main/java/com/android/common/bill/ads/bidding/AppOpenBiddingManager.kt#L219-L245) 对 AdMob/GAM 在无缓存、反射取价为 null 等情况下返回数值 0；随后 [候选构造](https://github.com/toukaRemax/remax_sdk/blob/48a427d/bill/src/main/java/com/android/common/bill/ads/bidding/AppOpenBiddingManager.kt#L275-L299) 仍可让已启用的平台以 0 参与并返回 `Available`。当插屏候选数值大于该 0 时，改道代码会因开屏结果不是 `Unavailable` 而选择 `redirect_to_interstitial_higher_ecpm`，而非 `primary_unavailable`。因此该 reason 既可能来自两边都得到有效价格后的比较，也可能包含开屏实际价格未知或未取得缓存、被当作 0 的情况；它本身不能区分这些场景，更不能证明开屏一定有可展示广告。

对已保存的云端 Google 1.0.5 AAB 做静态检查：依赖元数据标记 GMA Next-Gen `ads-mobile-sdk:1.2.1`；AAB 内的 `google_next_gen_preload_reflection_paths.json` 与 Bill 1.0.14 源码同名资产 SHA-256 相同（`f91a0b287acdae3e0c82d4990be94e686e547c04d5c84a2383a5c2023cf74124`），并配置了该版本的开屏/插屏常规反射路径。这证明该构建的静态依赖版本与配置条目相匹配，**不证明运行时 SDK 版本、内部字段路径或价格语义实际有效**，也不证明 Play 实际分发的包就是该 AAB。AppLovin 13.6.4 的本机缓存官方接口源码同时说明 `MaxAd.getRevenue()` 在收益不存在或尚不可用时返回 0；因此 0 也不能直接解释为真实零价。

进一步对这份 AAB 的 DEX 做只读结构检查：标准开屏和插屏实现类均继承包含字段 `a` 的父类；配置路径涉及的 `a`、`b`、`m` 字段及价格对象的 Long、精度、币种字段在该产物中均存在。Bill 的字段查找会沿父类向上搜索。因此，针对这两个标准实现，静态证据**不支持简单归因于这些字段被本次 R8 直接删除或改名**。字段存在不保证运行时中间对象非空、反射调用成功、价格已经可用或语义正确，也不能覆盖其他实现与 Play 实际分发包。仅进行了 DEX 静态读取，没有运行或修改 Google 渠道。

现有 378 次改道中各原因占比无法仅凭 reason 得出。待获数数访问后，应按广告平台、广告格式、可识别会话及设备时间核查竞价日志中两侧数值、`ad_bid_fail(no_cache_after_load)` 与反射失效日志；SDK 的 `bidding` 详细日志事件缺少可直接关联所有业务位置的统一 ID，时间邻近仅能作近似匹配，不能把近邻视为严格同一次竞价。

对同一 `bid_id`，Bill 还可能先给一个无缓存的平台上报 `ad_bid_fail(reason=no_cache_after_load)`，随后因为 0 价候选并列而让该平台胜出并上报 `ad_bid_win(cpm='0.00000000')`。这是代码允许的事件组合，**不是该平台已经成功填充或最终展示的证明**；展示阶段可能再次加载。1.0.16 只在 AdMob 多单元模式对无候选情形增加限制，不能将其推广到所有平台。

#### Pangle 同版本 SDK 的价格字段

1.0.5 云端 AAB 的依赖元数据标记 Pangle `pag-sdk-m:8.1.6.8`。只读检查本机对应 `pag-sdk-ad` AAR 的 `PAGAdEcpmInfo` 字节码：该类构造器将同一输入数值原样保存为 `getCpm()` 字符串，同时将其除以 1,000 保存为 `getRevenue()` 字符串，并有独立的 `getCurrency()`。Bill 1.0.14/1.0.16 对 Pangle `winEcpm` 取的是 `revenue` 并原样作为候选及 `ad_bid_win.cpm`，没有在该比较处读取币种或统一换汇。

因此，对**实际使用该构造器及默认 getter** 的 Pangle 候选，`ad_bid_win.cpm` 中的值与该对象的 `getCpm()` 相差 1,000 倍；这是字段口径差异，**不是证明跨平台比价相差 1,000 倍**。只有核实其他平台候选数值的单位、币种及运行时来源后才能判断排序是否可比。静态字节码不能证明线上具体实例、报价或当前 Play 包；不存在可用于量化受影响人数的线上数据。

### 远程广告位配置的就绪窗口

本项目当前代码在 [AdExt](../../app/src/main/java/com/example/aicleanphonestorage/app/ad/AdExt.kt) 中先检查 `AdSlotSwitchController.isEnabled`，检查未通过直接返回，尚未进入 Bill 的 `ad_position`。当前声明的 Core 1.0.15 中，[CoreModuleProvider](https://github.com/toukaRemax/remax_sdk/blob/0c99c59/core/src/main/java/net/corekit/core/provider/CoreModuleProvider.kt#L28-L35) 启动单次异步广告位读取；[配置控制器](https://github.com/toukaRemax/remax_sdk/blob/0c99c59/core/src/main/java/net/corekit/core/controller/AdSlotSwitchController.kt#L36-L58) 初始为空且未配置/读取失败默认关闭，[远程读取](https://github.com/toukaRemax/remax_sdk/blob/0c99c59/core/src/main/java/net/corekit/core/utils/ConfigRemoteManager.kt#L92-L121) 等待初始化最多约 30 秒。当前宿主的配置更新回调没有调用广告位 `reload`，代码搜索也未发现其他生产调用；因此首次读取失败或超时后，即使远程配置稍后成功，控制器在当前进程可能仍保持关闭。首次归因结果到达前还可能暂按自然用户分组读取开关。这里描述的是静态可能路径，不证明具体线上用户发生或广告位实际被关闭；需核对构建版本、启动日志、远程配置生效时刻与排除原因。

### 启动广告之前的 consent 等待

当前 [StartupActivity](../../app/src/main/java/com/example/aicleanphonestorage/feature/startup/StartupActivity.kt) 在准备、通知权限流程结束后调用 Bill 的 `gatherConsent`；调用结束后才置 `consentCompleted`。`StartupViewModel.canRequestAd()` 需要此标志，之后才 `beginAd()` 并进入广告阶段。因此事件时间中的首次启动到首页间隔可能包含广告之外的准备、权限和 consent 交互，不能直接当成广告加载时长。

在已核对的 [Bill 1.0.14 consent 实现](https://github.com/toukaRemax/remax_sdk/blob/48a427d/bill/src/main/java/com/android/common/bill/ads/util/GoogleMobileAdsConsentManager.kt#L87-L173) 中，如果没有缓存的国家检查结果，会在 IO 线程访问国家服务；OkHttp 的连接和读取超时各设为 3 秒，并开启连接失败重试，这不等于整个请求有 3 秒墙钟上限。成功检查后缓存结果，失败或异常路径不建立成功缓存；若判定需进入 UMP，还要等 SDK 回调及可能出现的用户交互。宿主这里没有对整个 consent 流程设置统一总超时。启动页的 3 秒离线退出倒计时从广告 `beginAd()` 之后才会开始，因此不能用它断言 consent 阶段最长 3 秒。上述均为静态路径；没有对应用户、国家、网络和日志时，不能断言该阶段发生了长等待，也不应通过跳过或绕过真实授权处理来修复耗时。

关键代码：新手页在广告回调及前台/焦点满足后导航 [DeviceScanActivity](../../app/src/main/java/com/example/aicleanphonestorage/feature/onboarding/DeviceScanActivity.kt)；真实垃圾扫描结果先于结果页和广告申请上报，后续导航在 [CleanupEntryCoordinator](../../app/src/main/java/com/example/aicleanphonestorage/feature/filecleaner/ui/CleanupEntryCoordinator.kt)；业务事件异步排队在 [BusinessTelemetry](../../app/src/main/java/com/example/aicleanphonestorage/core/analytics/BusinessTelemetry.kt)。广告位入口可能在 SDK position 前被远程开关或生命周期拦截，见 [AdExt](../../app/src/main/java/com/example/aicleanphonestorage/app/ad/AdExt.kt)。

通知代码还存在与项目持久规则值得核对的不一致：[CleanNotificationHost](../../app/src/main/java/com/example/aicleanphonestorage/feature/push/CleanNotificationHost.kt) 当前 `periodicPushEnabled` 返回 true，而项目规则描述旧周期推送和 WorkManager 默认关闭。非 Alarm 的 `Notific_Pull` 会刷新常驻通知，[TriggerCtrl](../../notification/src/main/java/io/docview/push/controller/TriggerCtrl.kt) 的常驻更新每次上报 `Notific_Show`。这是可见源码事实，尚不能确定它解释了该用户 3,047 次 Show 的全部原因或推断全体影响，需要进一步按设备日志与线上配置核验。

## 后续待完成

- 数数页面后续操作被浏览器权限机制拒绝，未执行的查询包括：对 11-05 无曝光用户的 Splash `session_id` 在足够长时间窗内配对终态；对新手点击无首页用户逐 session 配对广告关闭和下一次前台；按渠道/国家/设备和素材拆分留存；验证客户端原始时间与平台曝光报表。
- 查明上报 `ad_position` 到最终曝光未配对的真实比例，不能把前述用户数差直接当作 session 终态缺失数。普通竞价的 7 秒加载等待超时会继续竞价，不自动等于 show_fail。
- 当前广告时长 SQL 只排除 `NULL session_id`，未排除空串；应先检查空串数量，按 `trim(session_id) <> ''` 重新计算，避免空 session 将多次请求合并。按 `ad_platform + ad_format` 分层核对曝光触发回调，尤其不能把插屏关闭后追加开屏的耗时直接记成单次插屏耗时。
- 数数 SDK 源码启用了 APP_INSTALL、APP_START、APP_END 和 APP_VIEW_SCREEN 自动采集；此前个体 SQL 查询的是指定自定义业务与广告事件，不能称为全部安装/前台/退出事件。当前项目声明 `ThinkingAnalyticsSDK:3.0.2`，且已核查的 1.0.5 云端 AAB 依赖元数据也标记该版本；本机缓存的该版本源码定义自动事件名为 `ta_app_install`、`ta_app_start`、`ta_app_end`、`ta_app_view`。`ta_app_install` 只有 SDK 首装判断满足时才上报；仍需核对实际数数数据是否收到和如何排序，不能仅凭源码假定这些事件都存在。
- 个体用户是按“完成清理且次日回访、行为较多”有意选取的样本，存在幸存者/选择偏差；恢复权限后需要补充未进首页、无广告和未回访的对照样本。`#user_id` 是数数账号/访客映射后的分析身份，不应未经核实直接等同真实自然人；可先只查询该 ID 关联的 `#distinct_id` 与 `#device_id` 的去重数量，不把这些原始标识复制到报告。

### 待授权后执行：核查个体插屏与清理事件

以下是尚未执行的只读查询，沿用 1.0.5、已确认 Google Ads 样本 `1566968758797344868` 和数数本地日期。重点检查 `back_home_malware` 的 `ad_position` 与 `ad_show_fail` 是否有相同非空 `session_id`，以及中间是否有广告加载终态、其他插屏会话或进程前后台事件。`ad_bid_start` 和 `ad_bid_win` 没有由 Bill 主动带 position/session_id，不能仅因时间相邻认定属于此展示；后台取消原因、共享队列 pending 状态和用户是否实际看到广告也不在以下查询中。

```sql
SELECT "#event_time", "#event_name", position, ad_format, ad_platform,
       session_id, request_id, reason, page, entry, result, type
FROM ta.v_event_665
WHERE "$part_date" = '2026-11-02'
  AND "#user_id" = 1566968758797344868
  AND "#app_version" = '1.0.5'
  AND "#event_time" >= TIMESTAMP '2026-11-02 12:18:30'
  AND "#event_time" < TIMESTAMP '2026-11-02 12:34:30'
  AND "#event_name" IN (
    'app_launch','page_show','page_leave','feature_entry_click','clean_now_click',
    'junk_scan_result','ad_position','ad_impression','ad_show_fail','ad_close',
    'ad_start_load','ad_loaded','ad_load_fail','ad_bid_start','ad_bid_win','ad_bid_fail'
  )
ORDER BY "#event_time";
```

同一用户的自动采集事件与身份关联规模也可先做**汇总检查**；以下查询均尚未执行，不输出原始设备标识：

```sql
SELECT "#event_name", count(*) events, min("#event_time") first_seen, max("#event_time") last_seen
FROM ta.v_event_665
WHERE "$part_date" BETWEEN '2026-11-02' AND '2026-11-05'
  AND "#user_id" = 1566968758797344868 AND "#app_version" = '1.0.5'
  AND "#event_name" IN ('ta_app_install','ta_app_start','ta_app_end','ta_app_view')
GROUP BY 1 ORDER BY 1;

SELECT count(DISTINCT "#distinct_id") distinct_id_count,
       count(DISTINCT "#device_id") device_id_count
FROM ta.v_event_665
WHERE "$part_date" BETWEEN '2026-11-02' AND '2026-11-05'
  AND "#user_id" = 1566968758797344868 AND "#app_version" = '1.0.5';
```

应从同一版本、同一 Google Ads cohort 中分别量化并抽查“未出现首页”“Start Clean 后未出现首页”“首日完成清理但次日未回访”等用户组。此前案例按首日完成清理、次日回访并按功能点击数排序选出，属于行为丰富且留存的案例，不能用它代表流失者。

对于人口级终态统计，要选择已完整成熟的观察窗口，检查 `session_id IS NOT NULL AND trim(session_id) <> ''`，分别统计：有位置事件、同 session 曝光、同 session 失败、缺终态，以及改道失败后的另一 session 广告结果。跨类型改道无共同父请求 ID，不能用 session 直接把两种格式配对；需要在版本、用户与时间范围内做近邻估算并明确不确定性。查询分区与事件时间的时区一致性须先验证。

## 项目业务广告位与埋点对照

以下是当前工作区的静态调用关系；线上包是否与源码一致仍待校验。广告位请求前还受广告位开关、生命周期及风控检查影响；没有 `ad_position` 并不自动意味着广告 SDK 未初始化或平台无填充。正常 SDK 路径中 `ad_position` 生成格式专属 `session_id`；实际曝光是 `ad_impression`，`ad_show_fail` 可能是平台失败、检查限制或主动改道，`ad_close` 表示关闭回调。

| position / 格式 | 项目触发时机 | 分析时注意 |
| --- | --- | --- |
| `splash` / Splash 或改道 Interstitial | 启动页请求开屏；部分合格的热启动也走同位置 | 跨格式改道会创建新的 session；应按用户和位置整体看，也要区分冷/热启动与通知启动来源。 |
| `new_user_start_clean` / Interstitial | 合格的新用户完成设备信息扫描后点击 Start Clean | 广告回调后才推进首页；SDK 配置命中时插屏之后可能再出现同 position 的 Splash。设备扫描不是文件清理。 |
| `scan_complete_junk`、`duplicate`、`video`、`screenshots`、`photo`、`large`、`unused` / Interstitial | 对应真实扫描成功、页面仍满足前台条件后，由首页入口协调器申请；空结果也可进入成功出口 | 与设备信息扫描分开；权限拒绝、失败、取消、页面失焦、队列占用或广告位关闭均可能没有 SDK 位置事件。 |
| `clean_confirm_{junk,duplicate,video,screenshots,photo,large,unused}` / Interstitial | 对应文件业务的清理/压缩操作走确认动作时申请，广告回调后继续操作 | 是否出现确认页和广告位取决于业务路径；取消确认不应视为必然发出广告请求，结果页曝光与文件实际删除也需业务事件另行核对。 |
| `back_home_{junk,duplicate,video,screenshots,photo,large,unused}` / Interstitial | 对应功能或完成页返回首页后，由首页协调器按条件展示 | 实际请求还等待首页恢复、焦点和允许展示的状态；共用 Activity 级广告待处理状态，可能与新入口扫描导航互相等待。 |
| `scan_complete_virus` / Interstitial | 恶意软件扫描成功且结果尚未展示时申请 | 失败、取消、权限不足不走该成功出口；空结果的成功扫描也经过该出口。 |
| `scan_complete_notify`、`scan_complete_apps`、`scan_complete_network` / Interstitial | 各自业务扫描/准备成功后申请 | 各业务的扫描条件不同，不能将不同入口数量相加作为独立用户数。 |
| `scan_complete_speedtest` / Interstitial | 测网速成功且结果未揭示时申请 | 失败结果不走成功展示出口；广告回调后才揭示结果。 |
| `back_home_malware`、`back_home_notify`、`back_home_apps`、`back_home_network`、`back_home_speedtest` / Interstitial | 从对应功能流程返回首页后申请 | 受首页生命周期、焦点及广告队列状态约束；样本的 `back_home_malware` 正是优先复核对象。 |
| `uninstall_anyway` / Interstitial | 卸载挽留页点击 Uninstall Anyway 后申请 | 只适用于进入相应挽留流程的用户；回调后进入原因页，最终由用户在系统应用信息页面操作。 |
| `native_home` / Native | 首页原生广告容器准备就绪时申请 | 页面容器一般一次尝试，完成后普通 onResume 不自动再请求；未完成请求退后台取消后可重新尝试。 |
| `native_scanning` / Native | 多种功能共享的扫描加载弹窗在启用广告时申请 | 同一个位置合并多种业务，弹窗关闭、结果完成或生命周期变化可能影响曝光；12 秒无终态补报不等于第三方网络明确超时。 |
| `native_feature_{virus,junk,duplicate,video,screenshots,photo,large,unused,notify,apps,network}` / Native | 对应功能页的原生容器 | 具体功能页没有打开、容器未附着/前台不可用、开关或平台不可用时均可能没有曝光。 |
| `native_result_{virus,junk,duplicate,video,screenshots,photo,large,unused,notify}` / Native | 对应结果/完成页的原生容器 | 有结果页路由与来源判断；不存在的完成页不能仅凭拼接名称假定一定有请求。 |

映射依据：[InterstitialPlacements](../../app/src/main/java/com/example/aicleanphonestorage/app/ad/InterstitialPlacements.kt)、[NativeAdPlacements](../../app/src/main/java/com/example/aicleanphonestorage/app/ad/NativeAdPlacements.kt)、[CleanupOperationCoordinator](../../app/src/main/java/com/example/aicleanphonestorage/feature/filecleaner/ui/CleanupOperationCoordinator.kt)、[MalwareAdCoordinator](../../app/src/main/java/com/example/aicleanphonestorage/feature/malware/ui/MalwareAdCoordinator.kt) 和 [SpeedTestActivity](../../app/src/main/java/com/example/aicleanphonestorage/feature/speedtest/ui/SpeedTestActivity.kt)。`clean_confirm_network` 在源码中仅保留键名，当前不配置也不请求，不能将它的 0 展示直接判为异常。

`ad_bid_start` 包含竞价 ID、格式和参与平台，`ad_bid_win` 包含同一竞价 ID、胜出平台、耗时和价格；两者需按 `bid_id` 关联，Bill 业务参数不包含 position/session_id。跨类型竞价中，插屏内部平台 `ad_bid_win` 不等于插屏最终胜过开屏，更不等于实际曝光。加载结果还须关注 `ad_start_load`、`ad_loaded`、`ad_load_fail`，但其 `request_id` 与展示 `session_id` 并非所有平台都可无损关联。`ad_position.number` 是设备上按广告格式累计并持久化的触发次数，不是该位置独立次数或单次会话序号。

原生位补充：`native_home` 由首页列表行绑定后挂载容器，因此 `page_show(home)` 不保证广告位已触发；容器 attached 也不保证每一像素处于可见区域。扫描弹窗的 `native_scanning` 被多个入口复用，但文件删除/压缩实际执行阶段的 loading 状态设为不显示广告；病毒扫描完成且等待插屏期间不会加载对应原生位，结果揭示后才切至 `native_result_virus`。应用管理与流量的 `native_result_*` 是预留命名，当前并无对应完成页；测速和电池页不能凭名称推断一定有原生广告位。

## 查询记录

### 1.0.5 买量日活广告覆盖

SQL ID `20261106_094735_53830_wvhj2`；2026-11-06 17:47:35。人群是当天 1.0.5 有 `app_launch` 的用户，用户当前 `user_ad_network=Google Ads`；曝光人数要求同一天有 1.0.5 `ad_impression`。包含新老用户，不能与首日新增 cohort 混为一谈。

| 日期 | 启动用户 | 任意广告曝光用户 | 曝光覆盖率 | splash 位置曝光用户 | 曝光次数 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 10-30 | 115 | 92 | 80.0% | 84 | 341 |
| 10-31 | 78 | 59 | 75.6% | 53 | 254 |
| 11-01 | 113 | 88 | 77.9% | 82 | 438 |
| 11-02 | 119 | 92 | 77.3% | 86 | 410 |
| 11-03 | 115 | 96 | 83.5% | 90 | 434 |
| 11-04 | 104 | 83 | 79.8% | 72 | 357 |
| 11-05 | 105 | 70 | 66.7% | 65 | 392 |

这个口径下 11-05 的启动用户覆盖率为 70/105，并非广告平台 DAU 或所有安装用户的渗透率。不同日用户可能重叠，不能将每日人数加总成周去重人数。

对 11-05 进一步分解（SQL ID `20261106_095216_57173_wvhj2`）：105 个启动用户中 70 人有曝光、35 人无曝光；后者中 23 人有 `ad_position`，12 人当天没有任何 `ad_position`；10 人有 `ad_show_fail`，其中 1 人有 `risk_restricted`，14 人有首页曝光。失败、风控、首页这几组会重叠，不能相加。无 `ad_position` 可能来自请求前开关/生命周期、没有触发业务广告机会或埋点缺失，不能仅凭该结果判定具体原因；有 position 无 impression 也不等于一定显示失败，需按会话和平台对账。

由已保存的两个用户集合可推导：23 名有 splash/Splash 位置事件且当天无任何曝光的用户中，至少 13 人当天也没有任何 `ad_show_fail`（23 减去 35 名无曝光用户中最多 10 名有失败事件）。这是**用户/日集合下界**，不是 13 个缺终态 session；也不能排除跨日回调、上报延迟、生命周期取消或展示后未收到收益回调。该结果支持优先按 session 补查，但不能单独证明 SDK 故障。

对这 35 人的 SDK 事件再分组（SQL ID `20261106_095310_57773_wvhj2`），只取次数前 15 项；各项用户可重叠：

| 事件 | 位置 / 格式 | reason | 用户 | 次数 |
| --- | --- | --- | ---: | ---: |
| ad_position | splash / Splash | — | 23 | 28 |
| ad_position | native_scanning / Native | — | 3 | 10 |
| ad_show_fail | native_scanning / Native | Admob native ad no cached ad available | 3 | 9 |
| ad_position | splash / Interstitial | — | 5 | 5 |
| ad_show_fail | splash / Splash | redirect_to_interstitial_higher_ecpm | 5 | 5 |
| ad_position | back_home_junk / Interstitial | — | 4 | 4 |
| ad_position | native_feature_virus / Native | — | 2 | 3 |
| ad_show_fail | native_scanning / Native | timeout_no_terminal\|auto_compensate | 1 | 2 |
| ad_show_fail | splash / Interstitial | activity_destroyed | 2 | 2 |
| ad_position | back_home_duplicate / Interstitial | — | 1 | 2 |
| ad_show_fail | native_feature_virus / Native | timeout_no_terminal\|auto_compensate | 1 | 2 |
| ad_show_fail | back_home_junk / Interstitial | No ad available | 2 | 2 |
| ad_position | back_home_apps / Interstitial | — | 2 | 2 |
| ad_position | back_home_malware / Interstitial | — | 2 | 2 |
| ad_position | back_home_video / Interstitial | — | 1 | 1 |

其中 23 人不应被称作“SDK 没发起请求”；这些是用户/日事件分组而不是逐 session 的终态配对。

```sql
WITH p AS (
 SELECT e."#user_id" uid,max(IF(e."#event_name"='app_launch',1,0)) launch,
 max(IF(e."#event_name"='ad_impression',1,0)) imp
 FROM ta.v_event_665 e JOIN ta.v_user_665 u ON e."#user_id"=u."#user_id"
 WHERE e."$part_date"='2026-11-05' AND e."#app_version"='1.0.5'
 AND lower(trim(u.user_ad_network))='google ads' AND e."#event_name" IN ('app_launch','ad_impression') GROUP BY 1
)
SELECT e."#event_name" event,e.position,e.ad_format,coalesce(e.reason,'-') reason,
 count(DISTINCT e."#user_id") users,count(*) events
FROM ta.v_event_665 e JOIN p ON p.uid=e."#user_id" AND p.launch=1 AND p.imp=0
WHERE e."$part_date"='2026-11-05' AND e."#app_version"='1.0.5'
 AND e."#event_name" IN ('ad_position','ad_show_fail') GROUP BY 1,2,3,4 ORDER BY events DESC LIMIT 15;
```

```sql
WITH p AS (
 SELECT e."#user_id" uid,max(IF(e."#event_name"='app_launch',1,0)) launch,
 max(IF(e."#event_name"='ad_position',1,0)) pos,max(IF(e."#event_name"='ad_impression',1,0)) imp,
 max(IF(e."#event_name"='ad_show_fail',1,0)) fail,
 max(IF(e."#event_name"='ad_show_fail' AND e.reason='risk_restricted',1,0)) risk,
 max(IF(e."#event_name"='page_show' AND e.page='home',1,0)) home
 FROM ta.v_event_665 e JOIN ta.v_user_665 u ON e."#user_id"=u."#user_id"
 WHERE e."$part_date"='2026-11-05' AND e."#app_version"='1.0.5'
 AND lower(trim(u.user_ad_network))='google ads'
 AND e."#event_name" IN ('app_launch','ad_position','ad_impression','ad_show_fail','page_show') GROUP BY 1
)
SELECT count_if(launch=1) launched,count_if(launch=1 AND imp=1) exposed,
 count_if(launch=1 AND imp=0) no_impression,count_if(launch=1 AND imp=0 AND pos=1) pos_no_impression,
 count_if(launch=1 AND imp=0 AND pos=0) no_position,count_if(launch=1 AND imp=0 AND fail=1) fail_no_impression,
 count_if(launch=1 AND imp=0 AND risk=1) risk_no_impression,
 count_if(launch=1 AND imp=0 AND home=1) home_no_impression FROM p;
```

```sql
WITH p AS (
 SELECT date(e."#event_time") d,e."#user_id" uid,
 max(IF(e."#event_name"='app_launch',1,0)) launch,
 max(IF(e."#event_name"='ad_impression',1,0)) imp,
 max(IF(e."#event_name"='ad_impression' AND e.position='splash',1,0)) splash,
 sum(IF(e."#event_name"='ad_impression',1,0)) imp_events
 FROM ta.v_event_665 e JOIN ta.v_user_665 u ON e."#user_id"=u."#user_id"
 WHERE e."$part_date" BETWEEN '2026-10-30' AND '2026-11-05' AND e."#app_version"='1.0.5'
 AND lower(trim(u.user_ad_network))='google ads' AND e."#event_name" IN ('app_launch','ad_impression')
 GROUP BY 1,2
)
SELECT d,sum(launch) launched,count_if(launch=1 AND imp=1) imp_users,
 round(100.0*count_if(launch=1 AND imp=1)/sum(launch),1) imp_pct,
 count_if(launch=1 AND splash=1) splash_users,sum(IF(launch=1,imp_events,0)) imp_events
FROM p GROUP BY 1 ORDER BY 1;
```

### 新增用户首日行为和次留

- SQL ID：`20261106_093608_50439_wvhj2`；查询时间：2026-11-06 17:36:08，数数页面显示当地时间。
- cohort：2026-11-01 至 11-04 激活、当前归因为 Google Ads、激活当天有 1.0.5 `app_launch` 的用户；首日及次日只计 1.0.5 事件。

| 激活日期 | 新增用户 | 首日首页 | 首日广告位触发 | 首日至少一次曝光 | 次日启动 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 11-01 | 61 | 37 | 59 | 57 | 15 |
| 11-02 | 51 | 32 | 47 | 42 | 10 |
| 11-03 | 57 | 39 | 57 | 56 | 10 |
| 11-04 | 53 | 39 | 52 | 51 | 18 |
| 合计 | 222 | 147 | 215 | 206 | 53 |

首日首页 66.2%，至少一次广告曝光 92.8%，按 `app_launch` 的次日回访 23.9%。各指标是同日用户覆盖，不自动构成严格顺序漏斗。

```sql
WITH eligible AS (
  SELECT u."#user_id" uid, date(u."#active_time") d
  FROM ta.v_user_665 u
  WHERE u."#active_time" >= TIMESTAMP '2026-11-01 00:00:00'
    AND u."#active_time" < TIMESTAMP '2026-11-05 00:00:00'
    AND lower(trim(u.user_ad_network)) = 'google ads'
), p AS (
  SELECT c.uid, c.d,
    max(IF(date(e."#event_time")=c.d AND e."#event_name"='app_launch',1,0)) launch,
    max(IF(date(e."#event_time")=c.d AND e."#event_name"='page_show' AND e.page='home',1,0)) home,
    max(IF(date(e."#event_time")=c.d AND e."#event_name"='ad_position',1,0)) adpos,
    max(IF(date(e."#event_time")=c.d AND e."#event_name"='ad_impression',1,0)) imp,
    max(IF(date(e."#event_time")=date_add('day',1,c.d) AND e."#event_name"='app_launch',1,0)) d1
  FROM eligible c JOIN ta.v_event_665 e ON e."#user_id"=c.uid
    AND e."$part_date" BETWEEN '2026-11-01' AND '2026-11-05'
    AND e."#app_version"='1.0.5'
    AND e."#event_name" IN ('app_launch','page_show','ad_position','ad_impression')
  GROUP BY 1,2
)
SELECT d,count(*) users,sum(home) home,sum(adpos) adpos,sum(imp) impression,sum(d1) d1
FROM p WHERE launch=1 GROUP BY 1 ORDER BY 1;
```

### 新用户引导与首个首页事件

SQL ID `20261106_094509_52639_wvhj2`，2026-11-06 17:45:09。同一 222 人 cohort，以每个用户首条对应事件做顺序判断：156 人引导扫描页曝光，155 人首次完成时间不早于首次曝光，135 人完成后点击 Start Clean，107 人的首个首页曝光不早于点击；135 人中 128 人点击后记录到引导插屏广告位、109 人记录到该位置曝光。各位置事件没有与引导业务请求建立共同 ID，不能仅以这些计数精确归因某次广告导致流失；首个首页事件在点击前的重入用户会被保守排除。引导只覆盖符合该流程资格的用户，不应把所有 222 人当作引导曝光应该达到的分母。

引导资格还有具体路由条件：源码只对符合条件的桌面冷启动尝试新手流程；启动等待期间若收到新的通知或快捷入口，最新入口可替换原目的地并可能绕过设备扫描；真正到达首页后还会尝试将引导状态标记完成。见 [StartupViewModel](../../app/src/main/java/com/example/aicleanphonestorage/feature/startup/StartupViewModel.kt)、[StartupActivity](../../app/src/main/java/com/example/aicleanphonestorage/feature/startup/StartupActivity.kt) 和 [MainActivity](../../app/src/main/java/com/example/aicleanphonestorage/app/MainActivity.kt)。因此“222 减 156”不能当作流失数，需结合实际首个入口、通知进入事件、远程开关与引导状态判断；尚无线上分组规模。

补充 SQL ID `20261106_095129_56488_wvhj2`：135 人点击后当天有任意后续首页曝光的 108 人；27 人当天未见点击后的首页事件。其中 23 人当天出现该引导位置 `ad_impression`，3 人出现该位置 `ad_show_fail`，两种标记可能重叠，且该查询只按用户/当天关联，不能证明这些终态对应具体点击，更不能直接认定广告造成流失。1 人首次首页事件早于引导点击，并在该查询使用最后一次首页事件后补回了之前的保守首事件算法。

源码中另一个可能影响 135 次点击到 128 位广告触发的环节：`new_user_start_clean_click` 在异步持久化 `interstitialStarted` 之前发送，持久化成功后才设置 `requestAd`；异常时页面显示保存失败并允许重试，而当前未看到专门的保存失败埋点。重试不重复发送点击事件。见 [DeviceScanViewModel](../../app/src/main/java/com/example/aicleanphonestorage/feature/onboarding/DeviceScanViewModel.kt) 和 [DeviceScanRenderer](../../app/src/main/java/com/example/aicleanphonestorage/feature/onboarding/DeviceScanRenderer.kt)。这只是可能解释之一，不能推断七人的具体原因或把该差额全部归给存储失败。`new_user_scan_finish` 在非引擎设备字段读取异常后也可能以 Unknown 完成，因此该事件不证明每一字段均成功读取。

```sql
WITH cohort AS (
 SELECT DISTINCT u."#user_id" uid,date(u."#active_time") d
 FROM ta.v_user_665 u JOIN ta.v_event_665 a ON a."#user_id"=u."#user_id"
 AND date(a."#event_time")=date(u."#active_time")
 AND a."$part_date" BETWEEN '2026-11-01' AND '2026-11-04'
 AND a."#event_name"='app_launch' AND a."#app_version"='1.0.5'
 WHERE u."#active_time">=TIMESTAMP '2026-11-01 00:00:00'
 AND u."#active_time"<TIMESTAMP '2026-11-05 00:00:00'
 AND lower(trim(u.user_ad_network))='google ads'
),p AS (
 SELECT c.uid,min(IF(e."#event_name"='new_user_start_clean_click',e."#event_time",NULL)) tap,
 min(IF(e."#event_name"='page_show' AND e.page='home',e."#event_time",NULL)) firsthome,
 max(IF(e."#event_name"='page_show' AND e.page='home',e."#event_time",NULL)) lasthome,
 max(IF(e."#event_name"='ad_impression' AND e.position='new_user_start_clean',1,0)) adimp,
 max(IF(e."#event_name"='ad_show_fail' AND e.position='new_user_start_clean',1,0)) fail
 FROM cohort c LEFT JOIN ta.v_event_665 e ON e."#user_id"=c.uid AND date(e."#event_time")=c.d
 AND e."$part_date" BETWEEN '2026-11-01' AND '2026-11-04' AND e."#app_version"='1.0.5'
 AND e."#event_name" IN ('new_user_start_clean_click','page_show','ad_impression','ad_show_fail') GROUP BY 1
)
SELECT count_if(tap IS NOT NULL) clicked,count_if(tap IS NOT NULL AND lasthome>=tap) home_after,
 count_if(tap IS NOT NULL AND firsthome<tap) home_before,
 count_if(tap IS NOT NULL AND (lasthome IS NULL OR lasthome<tap)) no_home_after,
 count_if(tap IS NOT NULL AND adimp=1 AND (lasthome IS NULL OR lasthome<tap)) exposed_no_home,
 count_if(tap IS NOT NULL AND fail=1 AND (lasthome IS NULL OR lasthome<tap)) fail_no_home FROM p;
```

```sql
WITH cohort AS (
 SELECT DISTINCT u."#user_id" uid,date(u."#active_time") d
 FROM ta.v_user_665 u JOIN ta.v_event_665 a ON a."#user_id"=u."#user_id"
 AND date(a."#event_time")=date(u."#active_time")
 AND a."$part_date" BETWEEN '2026-11-01' AND '2026-11-04'
 AND a."#event_name"='app_launch' AND a."#app_version"='1.0.5'
 WHERE u."#active_time">=TIMESTAMP '2026-11-01 00:00:00'
 AND u."#active_time"<TIMESTAMP '2026-11-05 00:00:00'
 AND lower(trim(u.user_ad_network))='google ads'
), p AS (
 SELECT c.uid,
 min(IF(e."#event_name"='new_user_scan_exposure',e."#event_time",NULL)) scan,
 min(IF(e."#event_name"='new_user_scan_finish',e."#event_time",NULL)) finish,
 min(IF(e."#event_name"='new_user_start_clean_click',e."#event_time",NULL)) tap,
 min(IF(e."#event_name"='page_show' AND e.page='home',e."#event_time",NULL)) home,
 min(IF(e."#event_name"='ad_position' AND e.position='new_user_start_clean',e."#event_time",NULL)) adpos,
 min(IF(e."#event_name"='ad_impression' AND e.position='new_user_start_clean',e."#event_time",NULL)) adimp
 FROM cohort c LEFT JOIN ta.v_event_665 e ON e."#user_id"=c.uid AND date(e."#event_time")=c.d
 AND e."$part_date" BETWEEN '2026-11-01' AND '2026-11-04' AND e."#app_version"='1.0.5'
 AND e."#event_name" IN ('new_user_scan_exposure','new_user_scan_finish','new_user_start_clean_click',
 'page_show','ad_position','ad_impression') GROUP BY 1
)
SELECT count(*) users,count_if(scan IS NOT NULL) scan,count_if(finish>=scan) finished,
 count_if(finish>=scan AND tap>=finish) tapped,
 count_if(finish>=scan AND tap>=finish AND home>=tap) home_after,
 count_if(tap IS NOT NULL AND adpos>=tap) adpos,
 count_if(tap IS NOT NULL AND adimp>=tap) adimp FROM p;
```

### 首日首次启动、引导点击到首页的时钟差

SQL ID `20261106_094618_53151_wvhj2`，2026-11-06 17:46:18。相同 222 人首日 cohort，统计首次对应事件；仅计算当天确实观察到首页且时间顺序成立的用户，单位为秒。

| 时间差 | 配对用户 | 中位数 | P90 | 超过 60 秒的人数 |
| --- | ---: | ---: | ---: | ---: |
| 首次 app_launch → 首次首页 | 147 | 82 | 1,913 | 100 |
| 首次 Start Clean 点击 → 首次首页 | 107 | 27 | 432 | 29 |

这是日内两条事件的时钟差，可能包含离开应用再回来、权限/同意交互、广告展示和后台时间；长尾不能全部解释为广告等待，也不能推断未出现首页的用户耗时。按事件启动到首页统计中用户可能经历多次启动而首次首页出现在晚些时候；对新用户引导 `start_clean→home` 也是同样的保守口径。

```sql
WITH cohort AS (
 SELECT DISTINCT u."#user_id" uid,date(u."#active_time") d
 FROM ta.v_user_665 u JOIN ta.v_event_665 a ON a."#user_id"=u."#user_id"
 AND date(a."#event_time")=date(u."#active_time")
 AND a."$part_date" BETWEEN '2026-11-01' AND '2026-11-04'
 AND a."#event_name"='app_launch' AND a."#app_version"='1.0.5'
 WHERE u."#active_time">=TIMESTAMP '2026-11-01 00:00:00'
 AND u."#active_time"<TIMESTAMP '2026-11-05 00:00:00'
 AND lower(trim(u.user_ad_network))='google ads'
), p AS (
 SELECT c.uid,min(IF(e."#event_name"='app_launch',e."#event_time",NULL)) launch,
 min(IF(e."#event_name"='new_user_start_clean_click',e."#event_time",NULL)) tap,
 min(IF(e."#event_name"='page_show' AND e.page='home',e."#event_time",NULL)) home
 FROM cohort c LEFT JOIN ta.v_event_665 e ON e."#user_id"=c.uid AND date(e."#event_time")=c.d
 AND e."$part_date" BETWEEN '2026-11-01' AND '2026-11-04' AND e."#app_version"='1.0.5'
 AND e."#event_name" IN ('app_launch','new_user_start_clean_click','page_show') GROUP BY 1
), g AS (
 SELECT 'launch_to_first_home' metric,date_diff('second',launch,home) seconds FROM p WHERE home>=launch
 UNION ALL SELECT 'start_clean_to_first_home',date_diff('second',tap,home) FROM p WHERE home>=tap
)
SELECT metric,count(*) n,approx_percentile(seconds,0.5) p50,approx_percentile(seconds,0.9) p90,
 count_if(seconds>60) over_60s FROM g GROUP BY 1 ORDER BY 1;
```

### 首日行为与次日回访分层

SQL ID `20261106_094349_51944_wvhj2`；2026-11-06 17:43:50。同 222 人 cohort，广告曝光按首日事件次数统计，次留要求次日 1.0.5 `app_launch`。分组是观察性相关，曝光次数、停留时间、渠道和兴趣可能互相混杂，不是因果结论。

| 维度 | 分组 | 用户 | 次日启动人数 | 次留 |
| --- | --- | ---: | ---: | ---: |
| 曝光次数 | 0 | 16 | 4 | 25.0% |
| 曝光次数 | 1 | 52 | 13 | 25.0% |
| 曝光次数 | 2–3 | 68 | 14 | 20.6% |
| 曝光次数 | 4+ | 86 | 22 | 25.6% |
| 首日 cleaned 结果 | 否 | 156 | 36 | 23.1% |
| 首日 cleaned 结果 | 是 | 66 | 17 | 25.8% |
| 首日首页曝光 | 否 | 75 | 16 | 21.3% |
| 首日首页曝光 | 是 | 147 | 37 | 25.2% |
| 首日垃圾扫描结果 | 否 | 152 | 33 | 21.7% |
| 首日垃圾扫描结果 | 是 | 70 | 20 | 28.6% |

首日记录 4 次或以上广告曝光的有 86/222 人（38.7%），占有任意曝光者的 86/206（41.7%）；这里是事件计数，不能直接等同实际可见的广告次数或归因于单一位置，也没有控制使用时长、入口和业务深度。

例如，零曝光组仅 16 人、次留 4 人；按用户独立且可视为目标人群随机样本的假设，Wilson 95% 区间约 10.2%–49.5%。四次以上曝光组 22/86 的同类区间约 17.5%–35.7%。这些区间不能修正实际 cohort 的归因、分层及选择偏差；差异不显著不等于证明广告无害或有益。

```sql
WITH eligible AS (
 SELECT u."#user_id" uid,date(u."#active_time") d FROM ta.v_user_665 u
 WHERE u."#active_time">=TIMESTAMP '2026-11-01 00:00:00'
 AND u."#active_time"<TIMESTAMP '2026-11-05 00:00:00'
 AND lower(trim(u.user_ad_network))='google ads'
), p AS (
 SELECT c.uid,c.d,
 max(IF(date(e."#event_time")=c.d AND e."#event_name"='app_launch',1,0)) launch,
 max(IF(date(e."#event_time")=c.d AND e."#event_name"='page_show' AND e.page='home',1,0)) home,
 max(IF(date(e."#event_time")=c.d AND e."#event_name"='junk_scan_result',1,0)) scan,
 max(IF(date(e."#event_time")=c.d AND e."#event_name"='junk_result_show' AND e.type='cleaned',1,0)) cleaned,
 sum(IF(date(e."#event_time")=c.d AND e."#event_name"='ad_impression',1,0)) ads,
 max(IF(date(e."#event_time")=date_add('day',1,c.d) AND e."#event_name"='app_launch',1,0)) d1
 FROM eligible c JOIN ta.v_event_665 e ON e."#user_id"=c.uid
 AND e."$part_date" BETWEEN '2026-11-01' AND '2026-11-05' AND e."#app_version"='1.0.5'
 AND e."#event_name" IN ('app_launch','page_show','junk_scan_result','junk_result_show','ad_impression')
 GROUP BY 1,2
), g AS (
 SELECT 'home' dim,IF(home=1,'yes','no') segment,d1 FROM p WHERE launch=1
 UNION ALL SELECT 'scanned',IF(scan=1,'yes','no'),d1 FROM p WHERE launch=1
 UNION ALL SELECT 'cleaned',IF(cleaned=1,'yes','no'),d1 FROM p WHERE launch=1
 UNION ALL SELECT 'ad_count',CASE WHEN ads=0 THEN '0' WHEN ads=1 THEN '1'
   WHEN ads<=3 THEN '2-3' ELSE '4+' END,d1 FROM p WHERE launch=1
)
SELECT dim,segment,count(*) users,sum(d1) d1,round(100.0*sum(d1)/count(*),1) d1_pct
FROM g GROUP BY 1,2 ORDER BY 1,2;
```

### 已成熟的七日回访

SQL ID `20261106_094416_52157_wvhj2`，2026-11-06 17:44:16。按激活当天有 1.0.5 `app_launch`、当前归因 Google Ads 的用户筛选；D1/D7 也只计 1.0.5 `app_launch`。

| 激活日期 | 新增用户 | D1 | D7 |
| --- | ---: | ---: | ---: |
| 10-25 | 78 | 19 | 5 |
| 10-26 | 170 | 36 | 11 |
| 10-27 | 78 | 14 | 2 |
| 10-28 | 83 | 19 | 3 |
| 10-29 | 59 | 8 | 3 |
| 合计 | 468 | 96 | 24 |

合计 D1 为 20.5%，D7 为 5.1%。如果用户次日或第七日升级到其他版本，此严格版本口径不计入回访；不能与任意版本、任意事件口径混用。

```sql
WITH cohort AS (
 SELECT "#user_id" uid,date("#active_time") d FROM ta.v_user_665
 WHERE "#active_time">=TIMESTAMP '2026-10-20 00:00:00'
 AND "#active_time"<TIMESTAMP '2026-10-30 00:00:00'
 AND lower(trim(user_ad_network))='google ads'
), p AS (
 SELECT c.uid,c.d,
 max(IF(date(e."#event_time")=c.d,1,0)) d0,
 max(IF(date(e."#event_time")=date_add('day',1,c.d),1,0)) d1,
 max(IF(date(e."#event_time")=date_add('day',7,c.d),1,0)) d7
 FROM cohort c JOIN ta.v_event_665 e ON e."#user_id"=c.uid
 AND e."$part_date" BETWEEN '2026-10-20' AND '2026-11-05'
 AND e."#event_name"='app_launch' AND e."#app_version"='1.0.5'
 GROUP BY 1,2
)
SELECT d,count(*) users,sum(d1) d1,sum(d7) d7 FROM p WHERE d0=1 GROUP BY 1 ORDER BY 1;
```

### 首日功能兴趣与结果

SQL ID：`20261106_093632_50466_wvhj2`，2026-11-06 17:36:33；人群与前一查询相同。统计各事件内独立用户，同一用户可点击多个入口，人数不可相加。

| 事件 | 属性 | 用户 | 次数 |
| --- | --- | ---: | ---: |
| clean_now_click | — | 95 | 203 |
| feature_entry_click | junk | 95 | 203 |
| feature_entry_click | MalwareScan | 52 | 67 |
| feature_entry_click | notify | 24 | 35 |
| feature_entry_click | traffic | 18 | 28 |
| feature_entry_click | speedtest | 18 | 20 |
| feature_entry_click | unused | 15 | 17 |
| feature_entry_click | BatteryInfo | 14 | 15 |
| feature_entry_click | vedio | 13 | 15 |
| feature_entry_click | duplicatephoto | 13 | 15 |
| feature_entry_click | photo | 12 | 21 |
| feature_entry_click | screenshots | 12 | 14 |
| junk_result_show | cleaned | 66 | 107 |
| junk_result_show | already_clean | 6 | 7 |
| junk_scan_result | has_junk | 68 | 138 |
| junk_scan_result | empty | 11 | 16 |
| new_user_scan_exposure | — | 156 | 161 |
| new_user_scan_finish | — | 155 | 160 |
| new_user_start_clean_click | — | 135 | 135 |

查询共返回 21 行；上表为已读取行，尚有 2 行入口数据待核对。清理结果不同类别可能被同一用户多次触发。新用户设备扫描完成不等于文件已经清理；`clean_now_click` 和 `feature_entry_click(junk)` 是同一入口关联埋点，不能加总。

```sql
WITH cohort AS (
 SELECT DISTINCT u."#user_id" uid, date(u."#active_time") d
 FROM ta.v_user_665 u JOIN ta.v_event_665 a ON a."#user_id"=u."#user_id"
   AND date(a."#event_time")=date(u."#active_time")
   AND a."$part_date" BETWEEN '2026-11-01' AND '2026-11-04'
   AND a."#event_name"='app_launch' AND a."#app_version"='1.0.5'
 WHERE u."#active_time" >= TIMESTAMP '2026-11-01 00:00:00'
   AND u."#active_time" < TIMESTAMP '2026-11-05 00:00:00'
   AND lower(trim(u.user_ad_network))='google ads'
)
SELECT e."#event_name" event,
 CASE WHEN e."#event_name"='feature_entry_click' THEN coalesce(e.entry,'?')
      WHEN e."#event_name"='junk_scan_result' THEN coalesce(e.result,'?')
      WHEN e."#event_name"='junk_result_show' THEN coalesce(e.type,'?') ELSE '-' END detail,
 count(DISTINCT e."#user_id") users, count(*) events
FROM ta.v_event_665 e JOIN cohort c ON e."#user_id"=c.uid AND date(e."#event_time")=c.d
WHERE e."$part_date" BETWEEN '2026-11-01' AND '2026-11-04' AND e."#app_version"='1.0.5'
 AND e."#event_name" IN ('feature_entry_click','junk_scan_result','junk_result_show',
 'new_user_scan_exposure','new_user_scan_finish','new_user_start_clean_click','clean_now_click')
GROUP BY 1,2 ORDER BY 1,users DESC;
```

### 首页展示垃圾量与首日首次扫描量

SQL ID `20261106_094936_54648_wvhj2`，2026-11-06 17:49:37。与 222 人 cohort 相同，仅纳入首页有非空展示量、随后首日有非空扫描总量的 69 人；比较各用户的首次相关事件，非严格绑定同一轮操作。

| 指标 | 结果 |
| --- | ---: |
| 可比较用户 | 69 |
| 首页展示量中位数 | 495.9 MB |
| 实际扫描候选量中位数 | 15.2 MB |
| 展示量大于扫描量 | 61 人 |
| 扫描量大于 0 且展示量至少 2 倍 | 42 人 |
| 扫描量大于 0 且展示量至少 10 倍 | 28 人 |
| 扫描量为 0 | 15 人 |

代码确认买量首页量为虚拟值。两个中位数不等于用户逐一差值的中位数；两倍及十倍统计排除 0 分母，0 值另列。该差异可能影响信任，不能凭相关现象认定导致低留存。

```sql
WITH cohort AS (
 SELECT DISTINCT u."#user_id" uid,date(u."#active_time") d
 FROM ta.v_user_665 u JOIN ta.v_event_665 a ON a."#user_id"=u."#user_id"
 AND date(a."#event_time")=date(u."#active_time")
 AND a."$part_date" BETWEEN '2026-11-01' AND '2026-11-04'
 AND a."#event_name"='app_launch' AND a."#app_version"='1.0.5'
 WHERE u."#active_time">=TIMESTAMP '2026-11-01 00:00:00'
 AND u."#active_time"<TIMESTAMP '2026-11-05 00:00:00'
 AND lower(trim(u.user_ad_network))='google ads'
),p AS (
 SELECT c.uid,
 min_by(e.junk_size,e."#event_time") FILTER (WHERE e."#event_name"='home_state_show' AND e.junk_size IS NOT NULL) displayed,
 min(IF(e."#event_name"='home_state_show' AND e.junk_size IS NOT NULL,e."#event_time",NULL)) home_time,
 min_by(e.total_size,e."#event_time") FILTER (WHERE e."#event_name"='junk_scan_result' AND e.total_size IS NOT NULL) actual,
 min(IF(e."#event_name"='junk_scan_result' AND e.total_size IS NOT NULL,e."#event_time",NULL)) scan_time
 FROM cohort c JOIN ta.v_event_665 e ON e."#user_id"=c.uid AND date(e."#event_time")=c.d
 AND e."$part_date" BETWEEN '2026-11-01' AND '2026-11-04' AND e."#app_version"='1.0.5'
 AND e."#event_name" IN ('home_state_show','junk_scan_result') GROUP BY 1
)
SELECT count(*) matched,round(approx_percentile(displayed,0.5),1) home_p50,
 round(approx_percentile(actual,0.5),1) scan_p50,count_if(displayed>actual) home_larger,
 count_if(actual>0 AND displayed>=2*actual) at_least_2x,
 count_if(actual>0 AND displayed>=10*actual) at_least_10x,
 count_if(actual=0) actual_zero FROM p WHERE scan_time>=home_time;
```

### 首页清理事件顺序检查

SQL ID `20261106_094651_53390_wvhj2`，2026-11-06 17:46:51：222 人中，95 人出现 `clean_now_click`；49 人的首条 `junk_scan_result` 不早于首条点击，49 人的首条 junk 页面曝光不早于该扫描，45 人进一步有 `cleaned` 结果。这是对每个用户当天**各类首条事件**的保守顺序筛选，不是以每次操作关联 ID 构建的严格漏斗：如果同一用户先前已有扫描结果，或事件异步上报导致时间偏移，可能被排除；后一次成功进页也可能掩盖先前单次扫描未进页。结果中 `scan_no_page=0` 只代表该首事件算法没有识别到当天最终未进页，不能否定个体样本中多次扫描后才进页的现象。

```sql
WITH cohort AS (
 SELECT DISTINCT u."#user_id" uid,date(u."#active_time") d
 FROM ta.v_user_665 u JOIN ta.v_event_665 a ON a."#user_id"=u."#user_id"
 AND date(a."#event_time")=date(u."#active_time")
 AND a."$part_date" BETWEEN '2026-11-01' AND '2026-11-04'
 AND a."#event_name"='app_launch' AND a."#app_version"='1.0.5'
 WHERE u."#active_time">=TIMESTAMP '2026-11-01 00:00:00'
 AND u."#active_time"<TIMESTAMP '2026-11-05 00:00:00'
 AND lower(trim(u.user_ad_network))='google ads'
),p AS (
 SELECT c.uid,min(IF(e."#event_name"='clean_now_click',e."#event_time",NULL)) tap,
 min(IF(e."#event_name"='junk_scan_result',e."#event_time",NULL)) scan,
 min(IF(e."#event_name"='page_show' AND e.page='junk',e."#event_time",NULL)) page,
 min(IF(e."#event_name"='junk_result_show' AND e.type='cleaned',e."#event_time",NULL)) cleaned
 FROM cohort c LEFT JOIN ta.v_event_665 e ON e."#user_id"=c.uid AND date(e."#event_time")=c.d
 AND e."$part_date" BETWEEN '2026-11-01' AND '2026-11-04' AND e."#app_version"='1.0.5'
 AND e."#event_name" IN ('clean_now_click','junk_scan_result','page_show','junk_result_show') GROUP BY 1
)
SELECT count(*) users,count_if(tap IS NOT NULL) clicked,count_if(scan>=tap) scanned_after_click,
 count_if(scan>=tap AND page>=scan) result_page,
 count_if(scan>=tap AND page>=scan AND cleaned>=page) cleaned_after_page,
 count_if(scan>=tap AND (page IS NULL OR page<scan)) scan_no_page FROM p;
```

### 首日广告位分布

SQL ID：`20261106_093724_50558_wvhj2`，2026-11-06 17:37:25；人群与上述相同。触发和曝光分别按事件去重用户，不代表逐 session 配对转化。

| position | 格式 | 触发用户 | 触发次数 | 曝光用户 | 曝光次数 | 失败次数 |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| splash | Splash | 205 | 579 | 98 | 141 | 406 |
| splash | Interstitial | 147 | 378 | 135 | 302 | 61 |
| new_user_start_clean | Interstitial | 128 | 128 | 109 | 109 | 10 |
| native_scanning | Native | 76 | 282 | 56 | 153 | 129 |
| back_home_junk | Interstitial | 65 | 116 | 59 | 101 | 8 |
| scan_complete_virus | Interstitial | 34 | 66 | 32 | 62 | 2 |
| native_home | Native | 32 | 39 | 26 | 32 | 7 |
| back_home_malware | Interstitial | 25 | 28 | 14 | 14 | 4 |
| native_feature_virus | Native | 18 | 46 | 12 | 18 | 28 |
| back_home_apps | Interstitial | 15 | 22 | 13 | 17 | 2 |
| scan_complete_speedtest | Interstitial | 13 | 15 | 10 | 12 | 2 |
| back_home_speedtest | Interstitial | 11 | 12 | 7 | 7 | 3 |
| back_home_large | Interstitial | 11 | 14 | 8 | 11 | 0 |
| back_home_video | Interstitial | 10 | 10 | 7 | 7 | 0 |
| back_home_notify | Interstitial | 10 | 13 | 8 | 10 | 1 |

`splash` 中不同格式的人数有重叠；Splash 失败含转插屏，不能当最终失败。`native_scanning` 是多个扫描业务共用的位置。

仅将上述 `splash` 位置的 Splash 与 Interstitial 两种格式曝光事件合计，插屏为 302/443（68.2%）、开屏为 141/443（31.8%）；这是**事件次数**的结构，不是去重用户渗透率，也不是开屏改道成功率；其他格式未在该分母覆盖。相同 cohort 下，Splash 类型的 406 条失败中 378 条为高价改道（93.1%），说明该失败排行主要记录类型切换，不能当成 93.1% 的整体广告展示失败。

```sql
WITH cohort AS (
 SELECT DISTINCT u."#user_id" uid, date(u."#active_time") d
 FROM ta.v_user_665 u JOIN ta.v_event_665 a ON a."#user_id"=u."#user_id"
   AND date(a."#event_time")=date(u."#active_time")
   AND a."$part_date" BETWEEN '2026-11-01' AND '2026-11-04'
   AND a."#event_name"='app_launch' AND a."#app_version"='1.0.5'
 WHERE u."#active_time" >= TIMESTAMP '2026-11-01 00:00:00'
   AND u."#active_time" < TIMESTAMP '2026-11-05 00:00:00'
   AND lower(trim(u.user_ad_network))='google ads'
)
SELECT e.position,e.ad_format,
 count(DISTINCT IF(e."#event_name"='ad_position',e."#user_id",NULL)) pos_users,
 count_if(e."#event_name"='ad_position') pos_events,
 count(DISTINCT IF(e."#event_name"='ad_impression',e."#user_id",NULL)) imp_users,
 count_if(e."#event_name"='ad_impression') imp_events,
 count_if(e."#event_name"='ad_show_fail') fail_events
FROM ta.v_event_665 e JOIN cohort c ON e."#user_id"=c.uid AND date(e."#event_time")=c.d
WHERE e."$part_date" BETWEEN '2026-11-01' AND '2026-11-04' AND e."#app_version"='1.0.5'
 AND e."#event_name" IN ('ad_position','ad_impression','ad_show_fail')
GROUP BY 1,2 ORDER BY pos_users DESC LIMIT 15;
```

### 广告触发、曝光与关闭的时间差

SQL ID `20261106_094543_52893_wvhj2`，2026-11-06 17:45:43。同 222 人首日 cohort；按用户、位置、格式与 session_id 配对，单位秒，分位数为近似值。

| 位置 | 格式 | 曝光 session | 成功配对触发→曝光 | 触发→曝光 P50 / P90 | 成功配对曝光→关闭 | 曝光→关闭 P50 / P90 |
| --- | --- | ---: | ---: | --- | ---: | --- |
| new_user_start_clean | Interstitial | 109 | 109 | 7 / 13 | 74 | 23 / 93 |
| splash | Interstitial | 302 | 302 | 0 / 1 | 207 | 27 / 121 |
| splash | Splash | 141 | 141 | 5 / 14 | 98 | 22 / 209 |

这不是广告素材时长：`ad_close` 是 SDK 关闭埋点，用户切后台、广告回调缺失和未配对会影响结果。不同平台及格式的 `ad_impression` 回调时机也不相同：1.0.14 的 AdMob 插屏在 `onAdPaid`，Pangle 插屏在 `onAdShowed`，TopOn 插屏在 `onAdRevenuePaid`，而 TopOn 开屏在 `onAdShow`；混合多个平台后的分位数不能当作统一的展示起点，下一步应按 `ad_platform + ad_format` 分层。只对有配对终态的样本算分位数，不能代表所有会话；该查询按激活当天事件配对，跨日关闭会被排除，仅过滤 `NULL` 而未排除空 `session_id`，空串若存在可能将多次请求误合并，必须复核。开屏改道插屏后才新建插屏 `ad_position`，因此插屏自身 0 秒中位数不含此前开屏竞价等待，不能与开屏等待直接比较。插屏后续还可能追加同业务位置的开屏，见上文。

```sql
WITH cohort AS (
 SELECT DISTINCT u."#user_id" uid,date(u."#active_time") d
 FROM ta.v_user_665 u JOIN ta.v_event_665 a ON a."#user_id"=u."#user_id"
 AND date(a."#event_time")=date(u."#active_time")
 AND a."$part_date" BETWEEN '2026-11-01' AND '2026-11-04'
 AND a."#event_name"='app_launch' AND a."#app_version"='1.0.5'
 WHERE u."#active_time">=TIMESTAMP '2026-11-01 00:00:00'
 AND u."#active_time"<TIMESTAMP '2026-11-05 00:00:00'
 AND lower(trim(u.user_ad_network))='google ads'
), s AS (
 SELECT e."#user_id",e.position,e.ad_format,e.session_id,
 min(IF(e."#event_name"='ad_position',e."#event_time",NULL)) p,
 min(IF(e."#event_name"='ad_impression',e."#event_time",NULL)) i,
 min(IF(e."#event_name"='ad_close',e."#event_time",NULL)) x
 FROM ta.v_event_665 e JOIN cohort c ON e."#user_id"=c.uid AND date(e."#event_time")=c.d
 WHERE e."$part_date" BETWEEN '2026-11-01' AND '2026-11-04' AND e."#app_version"='1.0.5'
 AND e.position IN ('splash','new_user_start_clean')
 AND e."#event_name" IN ('ad_position','ad_impression','ad_close') AND e.session_id IS NOT NULL
 GROUP BY 1,2,3,4
)
SELECT position,ad_format,count_if(i IS NOT NULL) impressions,
 count_if(p IS NOT NULL AND i>=p) matched_pos_imp,
 approx_percentile(IF(p IS NOT NULL AND i>=p,date_diff('second',p,i),NULL),0.5) wait_p50,
 approx_percentile(IF(p IS NOT NULL AND i>=p,date_diff('second',p,i),NULL),0.9) wait_p90,
 count_if(i IS NOT NULL AND x>=i) matched_imp_close,
 approx_percentile(IF(i IS NOT NULL AND x>=i,date_diff('second',i,x),NULL),0.5) close_p50,
 approx_percentile(IF(i IS NOT NULL AND x>=i,date_diff('second',i,x),NULL),0.9) close_p90
FROM s GROUP BY 1,2 ORDER BY 1,2;
```

### 首日广告失败原因前 12 项

SQL ID：`20261106_093751_50588_wvhj2`；2026-11-06 17:37:52；同上 cohort。不同原因用户可重叠。

| 位置 | 格式 | reason | 用户 | 次数 |
| --- | --- | --- | ---: | ---: |
| splash | Splash | redirect_to_interstitial_higher_ecpm | 147 | 378 |
| native_scanning | Native | timeout_no_terminal\|auto_compensate | 37 | 81 |
| splash | Interstitial | ad_show_interrupted | 16 | 38 |
| native_scanning | Native | Admob native ad no cached ad available | 8 | 27 |
| splash | Interstitial | activity_destroyed | 15 | 21 |
| native_feature_virus | Native | timeout_no_terminal\|auto_compensate | 6 | 21 |
| native_scanning | Native | Pangle native: load returned null | 6 | 21 |
| splash | Splash | risk_restricted | 17 | 21 |
| splash | Splash | No ad available | 6 | 6 |
| native_home | Native | timeout_no_terminal\|auto_compensate | 6 | 6 |
| native_feature_virus | Native | Pangle native: load returned null | 2 | 6 |
| back_home_junk | Interstitial | No ad available | 3 | 4 |

自动补报是 SDK 原生广告 session 在 12 秒内没有收到曝光或失败终态时补报，不等于广告平台返回加载超时。该事件先锁定终态，迟到曝光可能被去重；须对照平台回调和具体 session 验证。

同一 222 人 cohort 的 `native_scanning` / Native 共 129 条 `ad_show_fail`；上述三个原因的事件次数恰好构成这 129 条：自动补报 81 次（62.8%）、AdMob 无缓存 27 次（20.9%）、Pangle 加载返回 null 21 次（16.3%）。这些比例以**该位置失败事件数**为分母，不是每次请求的失败率；用户与请求可能重复，也不能把自动补报直接当真实平台超时。

```sql
WITH cohort AS (
 SELECT DISTINCT u."#user_id" uid,date(u."#active_time") d
 FROM ta.v_user_665 u JOIN ta.v_event_665 a ON a."#user_id"=u."#user_id"
 AND date(a."#event_time")=date(u."#active_time")
 AND a."$part_date" BETWEEN '2026-11-01' AND '2026-11-04'
 AND a."#event_name"='app_launch' AND a."#app_version"='1.0.5'
 WHERE u."#active_time">=TIMESTAMP '2026-11-01 00:00:00'
 AND u."#active_time"<TIMESTAMP '2026-11-05 00:00:00'
 AND lower(trim(u.user_ad_network))='google ads'
)
SELECT e.position,e.ad_format,e.reason,count(DISTINCT e."#user_id") users,count(*) events
FROM ta.v_event_665 e JOIN cohort c ON e."#user_id"=c.uid AND date(e."#event_time")=c.d
WHERE e."$part_date" BETWEEN '2026-11-01' AND '2026-11-04'
 AND e."#app_version"='1.0.5' AND e."#event_name"='ad_show_fail'
GROUP BY 1,2,3 ORDER BY events DESC LIMIT 12;
```

### 用户路径样本选择

SQL ID：`20261106_093837_50624_wvhj2`，2026-11-06 17:38:38。候选用户均为上述 1.0.5 / Google Ads 新增 cohort，首日既有新用户引导点击又有 `junk_result_show(type=cleaned)`，次日有 `app_launch`；按首日功能入口点击次数降序选择，并不代表平均用户。`d1` 为次日启动事件次数，不是人数。

| 数数 #user_id | 激活日期 | 首日曝光次数 | 首日入口点击次数 | 清理结果次数 | 引导点击次数 | 次日启动次数 |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| 1566720261758136375 | 11-01 | 45 | 26 | 1 | 1 | 12 |
| 1566734575063810236 | 11-01 | 14 | 14 | 1 | 1 | 10 |
| 1566968758797344868 | 11-02 | 4 | 12 | 1 | 1 | 1 |
| 1567252127191937107 | 11-03 | 18 | 8 | 3 | 1 | 1 |
| 1567862322821607680 | 11-04 | 6 | 6 | 2 | 1 | 4 |

优先还原第三行：功能行为较丰富，广告次数较少，既有实际清理结果又有次日回访。该样本是人为选择的案例，不能外推至整个人群。

```sql
WITH cohort AS (
 SELECT DISTINCT u."#user_id" uid,date(u."#active_time") d
 FROM ta.v_user_665 u JOIN ta.v_event_665 a ON a."#user_id"=u."#user_id"
 AND date(a."#event_time")=date(u."#active_time")
 AND a."$part_date" BETWEEN '2026-11-01' AND '2026-11-04'
 AND a."#event_name"='app_launch' AND a."#app_version"='1.0.5'
 WHERE u."#active_time">=TIMESTAMP '2026-11-01 00:00:00'
 AND u."#active_time"<TIMESTAMP '2026-11-05 00:00:00'
 AND lower(trim(u.user_ad_network))='google ads'
)
SELECT c.uid,c.d,
 count_if(date(e."#event_time")=c.d AND e."#event_name"='ad_impression') ads,
 count_if(date(e."#event_time")=c.d AND e."#event_name"='feature_entry_click') clicks,
 count_if(date(e."#event_time")=c.d AND e."#event_name"='junk_result_show' AND e.type='cleaned') cleaned,
 count_if(date(e."#event_time")=c.d AND e."#event_name"='new_user_start_clean_click') guide,
 count_if(date(e."#event_time")=date_add('day',1,c.d) AND e."#event_name"='app_launch') d1
FROM cohort c JOIN ta.v_event_665 e ON e."#user_id"=c.uid
 AND e."$part_date" BETWEEN '2026-11-01' AND '2026-11-05' AND e."#app_version"='1.0.5'
 AND e."#event_name" IN ('ad_impression','feature_entry_click','junk_result_show','new_user_start_clean_click','app_launch')
GROUP BY 1,2
HAVING count_if(date(e."#event_time")=c.d AND e."#event_name"='junk_result_show' AND e.type='cleaned')>0
 AND count_if(date(e."#event_time")=c.d AND e."#event_name"='new_user_start_clean_click')>0
 AND count_if(date(e."#event_time")=date_add('day',1,c.d) AND e."#event_name"='app_launch')>0
ORDER BY clicks DESC LIMIT 5;
```

### 个体画像：1566968758797344868

用户属性查询 SQL ID `20261106_093905_50645_wvhj2`：`#active_time=2026-11-02 12:14:23.724`；`user_ad_network=Google Ads`，`user_campaign=AIClean_GG_3.0_WW_MJ`，`user_adgroup=Ad group 1`，`user_creative=Youtube YouTubeVideo`。`#user_id` 是数数内部用户关联 ID，不是直接识别真实姓名的字段；当前属性可能被后续归因更新，不能视为首次打开时已知的快照。

归因回调会截断 network、campaign、adgroup 和 creative 的长度；上述 `user_creative` 只是字段快照，不能证明素材的实际文案、画面或该用户被什么承诺吸引。判断买量意图需要对照对应广告平台中的真实素材及其有效投放时间。

另查首次 `app_launch` 的事件属性（SQL ID `20261106_094833_54028_wvhj2`）：`#install_time=2026-11-02 12:14:16.787`、首次事件时间 `12:14:24.161`、版本 1.0.5、国家委内瑞拉、机型 TECNO KI5k、Android 12。核对项目声明和该 AAB 的数数 SDK 3.0.2 元数据后，该版本 SDK 源码的 `#install_time` 取自 Android `PackageInfo.firstInstallTime`，再按照 SDK 时区生成；该字段与事件时间显示/采集时区是否一致仍待线上核验。按当前查询结果，两者表面相差约 7.4 秒，不能把这当作 Play 下载耗时。年龄、性别、个人身份和离开原因均不能由这些数据推断。该 19 位数数 ID 超过 JavaScript 安全整数范围，跨工具复制、存入电子表格或脚本时应按字符串保存，避免精度丢失。

```sql
SELECT "#event_time","#install_time","#app_version","#country","#device_model","#os_version"
FROM ta.v_event_665 WHERE "$part_date"='2026-11-02'
 AND "#user_id"=1566968758797344868 AND "#app_version"='1.0.5'
 AND "#event_name"='app_launch' ORDER BY "#event_time" LIMIT 1;
```

首段时间线 SQL ID `20261106_094022_50689_wvhj2`（11-02 13:00 前 71 条所选事件）；后续 SQL ID `20261106_094143_50781_wvhj2`（11-02 13:00 至 11-05，76 条所选事件）。两者保留页面、关键业务、广告、通知点击/进入等事件；省略通知后台 Show/Pull 和广告加载、竞价等底层事件，时区为数数查询页面的当地时间。以下将同一秒的关联事件合并，准确顺序以完整查询为准。

| 时间 | 事件与可观察行为 |
| --- | --- |
| 11-02 12:14:16–24 | 事件字段记录安装时间 12:14:16.787；12:14:24 `app_launch`，通知权限结果 `allow1`（Android 12 默认已授权，不表示此次点了允许）。 |
| 12:14:28–29 | 新用户设备扫描页曝光及完成；这不表示文件已清理。 |
| 12:14:39 | 点击 `new_user_start_clean_click`；请求 `new_user_start_clean` 插屏。 |
| 12:14:48–12:16:07 | 插屏曝光、随后关闭；12:16:08 首页曝光。曝光与关闭事件间约 79 秒，不能据此断言用户全程盯着广告或广告造成流失。 |
| 12:16:47–12:17:48 | 点击 MalwareScan；12:16:58 进入扫描页，12:17:28 扫描完成插屏曝光、12:17:47 关闭，12:17:48 病毒结果页曝光。期间有一次 `app_launch`，仅表示进程回到前台。 |
| 12:18:30–55 | 结果页离开，12:18:36 回到前台；12:18:37 触发 splash，12:18:41 开屏因插屏价高改道并有插屏曝光，12:18:50 插屏关闭；12:18:55 首页曝光，`back_home_malware` 插屏触发。 |
| 12:19:05–25 | 首页点击清理，`native_scanning` 请求失败（Pangle 返回 null）；12:19:25 垃圾扫描报告 `has_junk`。没有观察到对应 junk 页曝光。 |
| 12:19:37–51 | 再次点击清理，同一原生广告位再次 Pangle 失败；12:19:51 再次扫描出 `has_junk`。 |
| 12:20:14–29 | 第三次点击清理，同一原生广告位再次 Pangle 失败；12:20:29 再次扫描出 `has_junk`。 |
| 12:20:55–12:21:12 | 点击通知清理入口两次；有 `native_scanning` 触发和 Pangle 失败。 |
| 12:21:23–43 | 点击照片压缩入口两次；触发扫描原生位，观察到 12 秒无终态自动补报失败。补报与前面请求不能只凭邻近时间强行一一配对。 |
| 12:21:45、12:28:51 | 两次点击相似照片入口；两次扫描原生位均报 Pangle 返回 null。 |
| 12:33:34–12:34:11 | 第四次点击清理，原生位 Pangle 失败，12:33:53 扫描出 `has_junk`；12:34:11 首页离开，`back_home_malware` 位置有一条 `ad_show_interrupted`。尚未验证这条失败是否与先前的广告位触发属于同一 session。此前这些扫描结果后未观察到 junk 页曝光，但原因不能从事件单独确定。 |
| 20:05:50–59 | 用户点击通知并进入应用；splash 触发后 Pangle 开屏加载失败，随后进入首页。 |
| 20:06:40–20:09:18 | 再次点击清理，扫描原生位失败；20:07:00 扫描出 `has_junk`，20:07:01 进入 junk 页，20:07:09 和 20:07:36 有清理点击，20:09:18 `junk_result_show=cleaned`。用户有实际清理完成结果。 |
| 20:09:27–29 | 回首页，`back_home_junk` 插屏曝光。 |
| 20:19:15–20:20:10 | 再次点击通知进入；splash 从开屏转插屏，后续插屏报 `ad_show_interrupted`，该次未见插屏曝光。 |
| 11-03 08:46:22–36 | 点击通知回访，进入首页；约 10 秒后产生首页离开事件。 |
| 11-05 15:03:54–15:08:15 | 再次启动；先后两次点击清理，分别有 `has_junk`、junk 页、清理点击及 `cleaned` 结果；之后进入病毒扫描和结果页，最后离开首页。所查关键事件中该时段未见广告曝光；不能仅凭缺少 SDK 事件确定开关、风控或频控哪一个造成。 |

扫描完成埋点在结果页导航之前上报；之后还有进度收尾、插屏申请及页面生命周期检查。代码允许切后台或重复入口操作取消旧流程，实际原因需要补充会话级跳转/取消埋点或日志，不能直接认定 Pangle 原生失败造成未进结果页。

#### 该用户首页展示量与扫描/清理量

SQL ID `20261106_094904_54142_wvhj2`；2026-11-06 17:49:04。以下值来自对应埋点，业务统计将字节换算成十进制 MB。

| 时间 | 事件 | 数值 |
| --- | --- | ---: |
| 11-02 12:16:08 | `home_state_show.junk_size` | 523.3 MB（首页展示值） |
| 11-02 12:19:25 | `junk_scan_result.total_size` | 211.813379 MB（真实扫描候选总量） |
| 11-02 12:33:53 | 同上 | 211.963588 MB |
| 11-02 20:05:59 | `home_state_show.junk_size` | 406.7 MB（首页展示值） |
| 11-02 20:07:00 | `junk_scan_result.total_size` | 221.427013 MB |
| 11-02 20:09:18 | `junk_result_show.deleted_size` | 221.42534 MB |
| 11-03 08:46:27 | `home_state_show.junk_size` | 347.8 MB（首页展示值） |
| 11-05 15:03:58 | `home_state_show.junk_size` | 615.4 MB（首页展示值） |
| 11-05 15:04:29 | `junk_scan_result.total_size` | 19.99507 MB |
| 11-05 15:04:51 | `junk_result_show.deleted_size` | 19.470276 MB |

首页量由当前买量用户展示逻辑随机生成，不能解释为真实文件扫描量；该用户实际存在明显差距（11-05 首页 615.4 MB、随后扫描约 20.0 MB）。这是可复现的指标不一致，也是值得验证的信任体验风险，但数据不能证明此人注意到差异，也不能证明它造成低留存。

```sql
SELECT "#event_time" t,"#event_name" event,result,type,total_size,selected_size,deleted_size,junk_size
FROM ta.v_event_665 WHERE "$part_date" BETWEEN '2026-11-02' AND '2026-11-05'
 AND "#user_id"=1566968758797344868 AND "#app_version"='1.0.5'
 AND "#event_name" IN ('home_state_show','junk_scan_result','junk_clean_click','junk_result_show')
ORDER BY "#event_time";
```

```sql
SELECT date_format("#event_time",'%m-%d %H:%i:%s') t, "#event_name" event,
 coalesce(page,entry,position,'') place,coalesce(ad_format,'') fmt,
 coalesce(reason,result,type,'') detail
FROM ta.v_event_665
WHERE "$part_date" BETWEEN '2026-11-02' AND '2026-11-05'
 AND "#user_id"=1566968758797344868 AND "#app_version"='1.0.5'
 AND "#event_name" IN ('app_launch','page_show','page_leave','feature_entry_click',
 'clean_now_click','junk_scan_result','junk_clean_click','junk_result_show',
 'new_user_scan_exposure','new_user_scan_finish','new_user_start_clean_click',
 'ad_position','ad_impression','ad_show_fail','ad_click','ad_close',
 'Notific_Click','Notific_Enter','Notific_Allow_Result')
ORDER BY "#event_time";
```

#### 通知计数异常的解释边界

样本 11-02 至 11-05 的 1.0.5 所选事件共 4,196 条（SQL ID `20261106_093920_50653_wvhj2`），其中 `Notific_Show` 3,279 次、`Notific_Pull` 757 次；按来源汇总 SQL ID `20261106_094247_51302_wvhj2` 显示，3,047 次 Show 为 `resident` / `Notific_Type=4`，另有 65 次 FCM Show、50 次 unlock Show、38 次 keepalive Show、30 次 alarmmanager Show；Pull 中 `permanent` 452、FCM `ALL_TOKEN` 66、FCM `localPush` 66、unlock `localPush` 56、timer 39、keepalive 39、alarmmanager 30。`Notific_Click` 和 `Notific_Enter` 各 3 次。

在当前源码中，`Notific_Pull(topic=permanent)` 来自 [CoreService.restoreWork](../../notification/src/main/java/io/docview/push/service/CoreService.kt) 完成常驻刷新及监听注册后的成功路径，不是普通 15 分钟 timer；同一运行中 Service session 的重复 start 不重复执行 `beginWork`。若线上包与该源码一致且没有事件重复入库，452 条意味着这一成功路径被多次执行，仍不能据此断言是 452 次普通推送、系统杀进程或某个失败原因。下一步应核查 `via`、`from`、事件间隔以及进程/系统服务日志；现有代码中 `Notific_Show` 本身不产生 `Notific_Pull`，不能仅凭计数认定存在直接无限递归。

4,196 条是下方事件集合及 `LIKE 'Notific_%'` 的查询结果，不是用户全部埋点；SQL 中 `_` 为单字符通配符，保留原查询以便复核：

```sql
SELECT "#event_time" time,"#event_name" event,coalesce(page,entry,position,'') place,
 coalesce(ad_format,'') format,coalesce(reason,result,type,'') detail
FROM ta.v_event_665 WHERE "$part_date" BETWEEN '2026-11-02' AND '2026-11-05'
 AND "#user_id"=1566968758797344868 AND "#app_version"='1.0.5'
 AND ("#event_name" IN ('app_launch','page_show','page_leave','feature_entry_click',
 'clean_now_click','junk_scan_result','junk_clean_click','junk_result_show',
 'new_user_scan_exposure','new_user_scan_finish','new_user_start_clean_click',
 'ad_position','ad_impression','ad_show_fail','ad_click','ad_close')
 OR "#event_name" LIKE 'Notific_%') ORDER BY "#event_time";
```

源码中常驻通知更新会使用同一通知 ID 并上报 Show；因此 3,047 次不等同 3,047 条独立通知或用户实际看到 3,047 次。数值仍值得检查更新频率、触发源以及埋点重复；不能仅凭该样本断言造成低留存或证明存在无限循环。

另有需要复核的测量风险：当前 [BusinessTelemetry](../../app/src/main/java/com/example/aicleanphonestorage/core/analytics/BusinessTelemetry.kt) 使用容量 256、满时丢弃最旧项的共享队列；[CleanNotificationHost](../../app/src/main/java/com/example/aicleanphonestorage/feature/push/CleanNotificationHost.kt) 将 `Notific_Show` 送入同一队列，消费者还可能等待权限快照。如果事件在短时间密集进入、消费者受阻或初始化未就绪，理论上可能挤掉较早的业务事件，使未见首页/操作事件的部分缺口来自上报。该用户 3,047 次是多日累计，**不能证明发生过瞬时拥塞或事件丢失**；需核对 `BusinessMetrics` 中 `Startup queue overflow: dropped` 日志及时间粒度，并在隔离环境复现。该日志只在后续事件被消费者处理时输出；消费者一直未启动/阻塞或进程提前结束时，即使无此日志也不能排除丢失。

```sql
SELECT "#event_name" event,coalesce(trigger_source,'?') source,
 coalesce(cast("Notific_Type" AS varchar),'?') kind,coalesce(topic,'?') topic,count(*) n
FROM ta.v_event_665 WHERE "$part_date" BETWEEN '2026-11-02' AND '2026-11-05'
 AND "#user_id"=1566968758797344868 AND "#app_version"='1.0.5'
 AND "#event_name" IN ('Notific_Show','Notific_Pull','Notific_Click','Notific_Enter')
GROUP BY 1,2,3,4 ORDER BY n DESC LIMIT 15;
```
