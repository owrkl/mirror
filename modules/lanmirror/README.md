# وحدة Android المحلية `expo-lanmirror`

وحدة Expo Modules محلية مسجلة تلقائيًا من `modules/lanmirror/expo-module.config.json`.

## مكونات التنفيذ

- `LanMirrorModule.kt`: طلب `MediaProjection` عبر Expo Activity Result contract لكل جلسة؛ بدء الخدمة؛ اكتشاف peers باستخدام `NsdManager`; وإطلاق شاشة الاستقبال. يرسل أحداث Expo `onPeerFound`, `onPeerLost`, `onDiscoveryState`.
- `LanMirrorStreamService.kt`: خدمة Android foreground من نوع `mediaProjection`, تعلن `_lanmirror._tcp.` محليًا، وتربط TCP listener بعنوان IPv4 لشبكة Wi‑Fi المكتشفة (لا wildcard على جميع الواجهات)، ثم تلتقط الشاشة عبر `VirtualDisplay` وتشفّر H.264 بـ`MediaCodec`, وتلتقط صوت التطبيقات المتوافق عبر `AudioPlaybackCapture` و`AudioRecord` كـPCM.
- `LanMirrorReceiverActivity.kt`: اتصال TCP، استقبال الرسائل المؤطرة، فك H.264 عبر `MediaCodec` وعرضه في `SurfaceView` وتشغيل PCM عبر `AudioTrack`. لا تمر إطارات الوسائط عبر JS.
- `android/src/main/AndroidManifest.xml`: إعلان الخدمة foreground وإشعار الإيقاف وشاشة المستقبل والصلاحيات المرتبطة.

## عقد النقل التجريبي

كل رسالة TCP هي `type:uint8 | length:int32 big-endian | payload:length bytes`. الأنواع: `1` ترويسة JSON لـH.264 وأبعاد الفيديو وCSD، `2` عينات H.264، `3` PCM signed 16-bit little-endian stereo 44.1 kHz. لا يوجد TLS أو مصادقة؛ هذه وصلة شبكة محلية لمستقبل واحد فقط. الصوت الداخلي لا يلتقط الميكروفون، لكنه يتطلب `RECORD_AUDIO` runtime permission من Android، وقد تمنع سياسة تطبيق المصدر الالتقاط.

## الحالة

اجتازت ملفات TypeScript `pnpm check` بعد توصيل الجسر والواجهة. لم يتوفر Android SDK/adb في بيئة العمل، لذلك لم يُجر Gradle compile أو manifest merge أو تجربة جهازين، ولم يُنتج APK. راجع `/TODO.md` لمعرفة العمل المفتوح؛ لا تعتبر `isStreamingReady()` أو Autolinking دليلًا على نجاح اتصال الوسائط الفعلي.
