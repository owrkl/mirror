import { useEffect, useState } from "react";
import { ActivityIndicator, PermissionsAndroid, Platform, Pressable, ScrollView, StyleSheet, Text, View } from "react-native";
import { SafeAreaView } from "react-native-safe-area-context";
import { MaterialCommunityIcons } from "@expo/vector-icons";
import { getNativeMirror, isNativeMirrorAvailable, subscribeToMirrorEvents, type MirrorPeer, type MirrorRole } from "@/lib/mirroring/native";

const color = { ink: "#0D1B2A", mint: "#53E0C1", amber: "#E7B56A", paper: "#F4F7F5", white: "#FFFFFF", text: "#122235", muted: "#667585", line: "#DFE7E4" };

export default function LanMirrorScreen() {
  const [role, setRole] = useState<MirrorRole>("sender");
  const [status, setStatus] = useState("اختر دور هذا الجهاز للبدء");
  const [busy, setBusy] = useState(false);
  const [active, setActive] = useState(false);
  const [discovering, setDiscovering] = useState(false);
  const [peers, setPeers] = useState<MirrorPeer[]>([]);
  const ready = isNativeMirrorAvailable();

  useEffect(() => subscribeToMirrorEvents((event) => {
    if (event.type === "peerFound") {
      setPeers((current) => current.some((peer) => peer.host === event.peer.host && peer.port === event.peer.port) ? current : [...current, event.peer]);
    } else if (event.type === "peerLost") {
      setPeers((current) => current.filter((peer) => peer.name !== event.name));
    } else {
      setDiscovering(event.active);
      if (event.error) setStatus("تعذّر اكتشاف الأجهزة؛ تحقق من اتصال الجهازين بالشبكة نفسها.");
    }
  }), []);

  const startCast = async () => {
    if (Platform.OS !== "android") { setStatus("معاينة الويب تعرض الواجهة فقط ولا تنقل وسائط."); return; }
    if (!ready) { setStatus("ابنِ نسخة Android أصلية من لوحة Manus لتفعيل وحدة البث المحلية."); return; }
    setBusy(true);
    try {
      let audioAllowed = false;
      let notificationsAllowed = true;
      if (Platform.Version >= 29) {
        const result = await PermissionsAndroid.request(PermissionsAndroid.PERMISSIONS.RECORD_AUDIO, {
          title: "السماح بالتقاط صوت تشغيل التطبيقات",
          message: "يتطلب Android إذن RECORD_AUDIO لواجهة AudioPlaybackCapture. يستخدمه التطبيق لالتقاط صوت تشغيل التطبيقات فقط؛ لا يفتح الميكروفون ولا يسجل صوتك.",
          buttonPositive: "متابعة", buttonNegative: "فيديو فقط",
        });
        audioAllowed = result === PermissionsAndroid.RESULTS.GRANTED;
      }
      if (Platform.Version >= 33) {
        const result = await PermissionsAndroid.request(PermissionsAndroid.PERMISSIONS.POST_NOTIFICATIONS, {
          title: "إظهار إشعار البث",
          message: "يسمح الإشعار بمعرفة أن الشاشة تُبث وإيقاف الجلسة بسرعة.",
          buttonPositive: "السماح", buttonNegative: "ليس الآن",
        });
        notificationsAllowed = result === PermissionsAndroid.RESULTS.GRANTED;
      }
      setStatus("وافق على مشاركة الشاشة في نافذة Android؛ يلزم تأكيد MediaProjection لكل جلسة…");
      await getNativeMirror().requestScreenCaptureConsent();
      const result = await getNativeMirror().startCasting();
      setActive(true);
      setStatus(`${result.message ?? "أُرسل طلب بدء المرسل؛ لم يتأكد اتصال المستقبل بعد."}${audioAllowed ? "" : " إذن صوت التطبيقات غير ممنوح؛ يستمر الفيديو فقط."}${notificationsAllowed ? "" : " قد لا يظهر إشعار البث في درج الإشعارات."}`);
    } catch (error) { setStatus(error instanceof Error ? error.message : "تعذّر بدء البث؛ تحقق من موافقة النظام."); }
    finally { setBusy(false); }
  };

  const discover = async () => {
    if (Platform.OS !== "android" || !ready) { setStatus("اكتشاف الأجهزة متاح في بناء Android الأصلي فقط."); return; }
    setPeers([]); setBusy(true); setStatus("جارٍ البحث عن أجهزة البث عبر NSD/mDNS محليًا…");
    try { await getNativeMirror().startDiscovery(); setDiscovering(true); }
    catch (error) { setStatus(error instanceof Error ? error.message : "تعذّر بدء اكتشاف أجهزة LAN."); }
    finally { setBusy(false); }
  };

  const connect = async (peer: MirrorPeer) => {
    setBusy(true); setStatus(`جارٍ الاتصال بـ ${peer.name} داخل الشبكة المحلية…`);
    try {
      await getNativeMirror().stopDiscovery();
      setDiscovering(false);
      await getNativeMirror().startReceiver(peer.host, peer.port);
      setActive(false); setStatus(`فُتحت شاشة الاستقبال لـ ${peer.name}. تعرض الشاشة حالة الاتصال بعد اكتماله؛ وإذا فشل فستظهر الرسالة هناك.`);
    } catch (error) { setStatus(error instanceof Error ? error.message : "تعذّر الاتصال بالجهاز المكتشف."); }
    finally { setBusy(false); }
  };

  const stop = async () => {
    setBusy(true);
    try { if (ready && Platform.OS === "android") await getNativeMirror().stopSession(); } catch { /* reset visible state if the other device has left */ }
    setActive(false); setDiscovering(false); setPeers([]); setBusy(false); setStatus("تم إيقاف الجلسة وتحرير موارد الالتقاط والاتصال.");
  };

  return <SafeAreaView style={s.safe} edges={["top", "bottom"]}><ScrollView contentContainerStyle={s.page}>
    <View style={s.header}><View style={s.mark}><MaterialCommunityIcons name="cast-connected" size={26} color={color.mint}/></View><View style={s.headText}><Text style={s.eyebrow}>مشاركة شاشة على الشبكة المحلية</Text><Text style={s.title}>مرآة محلية</Text></View><View style={s.badge}><MaterialCommunityIcons name="wifi" size={15} color={color.ink}/><Text style={s.badgeText}>LAN فقط</Text></View></View>
    <View style={s.hero}><View style={s.heroHead}><Text style={s.heroLabel}>حالة الجلسة</Text><View style={[s.dot,{backgroundColor:active?(role==="sender"?color.amber:color.mint):busy?color.amber:"#C45454"}]}/></View><View style={s.devices}><MaterialCommunityIcons name="cellphone" size={54} color={color.mint}/><MaterialCommunityIcons name="access-point" size={34} color={color.mint}/><MaterialCommunityIcons name="monitor" size={56} color="#C8D5DC"/></View><Text style={s.statusTitle}>{active?(role==="sender"?"تم إرسال طلب البث":"الجلسة نشطة"):busy?"جارٍ التحضير":"بانتظار اختيارك"}</Text><Text style={s.status}>{status}</Text>{busy&&<ActivityIndicator color={color.mint} style={{marginTop:8}}/>}<View style={s.local}><MaterialCommunityIcons name="shield-check-outline" size={16} color={color.mint}/><Text style={s.localText}>اتصال مباشر بين الجهازين؛ لا خادم أو وسيط سحابي</Text></View></View>
    <Text style={s.section}>اختر دور هذا الجهاز</Text><View style={s.roles}><Role selected={role==="sender"} icon="cellphone-play" title="بث الشاشة" sub="شارك شاشة هذا الجهاز" disabled={active||busy} onPress={()=>{setRole("sender");setStatus("سيبث هذا الجهاز الشاشة وصوت التطبيقات المسموح بالتقاطه.");}}/><Role selected={role==="receiver"} icon="monitor-eye" title="استقبال" sub="اعرض بث الجهاز الآخر" disabled={active||busy} onPress={()=>{setRole("receiver");setStatus("اكتشف جهاز البث على شبكة Wi‑Fi المحلية.");}}/></View>
    {role==="sender"?<Pressable disabled={busy} onPress={active||busy?stop:startCast} style={({pressed})=>[s.button,pressed&&{opacity:.78},busy&&{opacity:.7}]}><MaterialCommunityIcons name={active||busy?"stop-circle-outline":"cast"} size={21} color={color.ink}/><Text style={s.buttonText}>{active||busy?"إيقاف الجلسة":"ابدأ بث الشاشة"}</Text></Pressable>:<Pressable disabled={busy} onPress={discovering?stop:discover} style={s.button}><MaterialCommunityIcons name={discovering?"stop-circle-outline":"magnify-scan"} size={21} color={color.ink}/><Text style={s.buttonText}>{discovering?"إيقاف البحث":"ابحث عن أجهزة البث"}</Text></Pressable>}
    {role==="sender"&&<View style={s.note}><MaterialCommunityIcons name="record-rec" size={19} color={color.ink}/><View style={{flex:1}}><Text style={s.noteTitle}>موافقة Android لكل جلسة</Text><Text style={s.noteText}>MediaProjection يطلب موافقتك قبل كل بث. يظهر إشعار أثناء مشاركة الشاشة ويمكنك الإيقاف منه. لا يتجاوز التطبيق حظر الالتقاط الذي تفرضه التطبيقات.</Text></View></View>}
    {role==="receiver"&&<View style={s.peers}><Text style={s.section}>الأجهزة المكتشفة</Text>{peers.length===0?<Text style={s.noteText}>{discovering?"لم يظهر جهاز بعد؛ تحقق من شبكة Wi‑Fi نفسها وعدم عزل الأجهزة.":"ابدأ البحث لاكتشاف المرسِل عبر NSD/mDNS."}</Text>:peers.map((peer)=><Pressable key={`${peer.host}:${peer.port}`} onPress={()=>connect(peer)} style={s.peer}><MaterialCommunityIcons name="cast-connected" size={20} color={color.ink}/><View style={{flex:1}}><Text style={s.roleTitle}>{peer.name}</Text><Text style={s.roleSub}>{peer.host}:{peer.port}</Text></View><MaterialCommunityIcons name="chevron-left" size={20} color={color.muted}/></Pressable>)}</View>}
    <View style={s.limits}><Text style={s.limitsTitle}>الصوت والخصوصية</Text><Text style={s.limit}>• صوت التطبيقات يتطلب Android 10+ وإذن RECORD_AUDIO runtime من Android، رغم أن التطبيق لا يستخدم الميكروفون ولا يسجّل صوته.</Text><Text style={s.limit}>• الإذن اختياري للبث: عند رفضه يستمر الفيديو فقط؛ وقد تمنع التطبيقات صوتها حتى مع الإذن.</Text><Text style={s.limit}>• TCP مباشر داخل LAN فقط. النقل MVP غير مشفر ولا يضيف مصادقة جهاز؛ استخدم شبكة موثوقة.</Text></View>
    <Text style={s.footer}>{ready?"وحدة Android الأصلية متاحة":"معاينة الويب للواجهة فقط؛ لا تنفذ النقل الأصلي"}</Text>
  </ScrollView></SafeAreaView>;
}

function Role({selected,icon,title,sub,onPress,disabled=false}:{selected:boolean;icon:keyof typeof MaterialCommunityIcons.glyphMap;title:string;sub:string;onPress:()=>void;disabled?:boolean}) { return <Pressable disabled={disabled} accessibilityRole="button" accessibilityState={{selected,disabled}} onPress={onPress} style={[s.role,selected&&s.roleActive,disabled&&{opacity:.65}]}><View style={[s.roleIcon,selected&&{backgroundColor:color.mint}]}><MaterialCommunityIcons name={icon} size={22} color={color.ink}/></View><Text style={s.roleTitle}>{title}</Text><Text style={s.roleSub}>{sub}</Text><View style={[s.radio,selected&&s.radioActive]}/></Pressable>; }

const s=StyleSheet.create({safe:{flex:1,backgroundColor:color.paper},page:{padding:20,paddingTop:12,paddingBottom:32,maxWidth:600,width:"100%",alignSelf:"center"},header:{flexDirection:"row",alignItems:"center",gap:11,marginBottom:22},mark:{width:48,height:48,borderRadius:16,backgroundColor:color.ink,alignItems:"center",justifyContent:"center"},headText:{flex:1,alignItems:"flex-start"},eyebrow:{color:color.muted,fontSize:11,textAlign:"right",writingDirection:"rtl"},title:{fontSize:22,fontWeight:"800",color:color.text,writingDirection:"rtl"},badge:{flexDirection:"row",alignItems:"center",gap:5,paddingHorizontal:10,paddingVertical:7,borderRadius:20,backgroundColor:"#E5F8F3"},badgeText:{color:color.ink,fontWeight:"700",fontSize:12},hero:{backgroundColor:color.ink,borderRadius:26,padding:20,minHeight:270,marginBottom:23},heroHead:{flexDirection:"row",justifyContent:"space-between",alignItems:"center"},heroLabel:{color:"#AABBC6",fontSize:13,writingDirection:"rtl"},dot:{width:9,height:9,borderRadius:5},devices:{height:110,flexDirection:"row",alignItems:"center",justifyContent:"center",gap:16},statusTitle:{color:color.white,fontSize:19,fontWeight:"800",textAlign:"center",writingDirection:"rtl"},status:{color:"#AABBC6",fontSize:13,textAlign:"center",lineHeight:20,marginTop:5,writingDirection:"rtl"},local:{borderTopWidth:1,borderTopColor:"#263B4D",marginTop:15,paddingTop:12,flexDirection:"row",justifyContent:"center",alignItems:"center",gap:7},localText:{color:"#C8D5DC",fontSize:11,writingDirection:"rtl"},section:{fontSize:16,fontWeight:"800",color:color.text,textAlign:"right",writingDirection:"rtl",marginBottom:12},roles:{flexDirection:"row",gap:11,marginBottom:16},role:{flex:1,minHeight:142,backgroundColor:color.white,borderWidth:1.5,borderColor:color.line,borderRadius:20,padding:14,alignItems:"flex-start"},roleActive:{backgroundColor:"#F1FFFA",borderColor:color.mint},roleIcon:{width:36,height:36,borderRadius:12,backgroundColor:"#F0F3F5",alignItems:"center",justifyContent:"center",marginBottom:9},roleTitle:{fontSize:15,fontWeight:"800",color:color.text,writingDirection:"rtl"},roleSub:{fontSize:11,color:color.muted,marginTop:4,writingDirection:"rtl"},radio:{position:"absolute",top:14,right:13,width:17,height:17,borderRadius:9,borderWidth:1.5,borderColor:"#A8B4BD"},radioActive:{borderColor:color.ink,backgroundColor:color.mint},button:{minHeight:54,borderRadius:17,backgroundColor:color.mint,flexDirection:"row",alignItems:"center",justifyContent:"center",gap:9,marginBottom:14},buttonText:{fontSize:15,fontWeight:"800",color:color.ink,writingDirection:"rtl"},note:{flexDirection:"row",alignItems:"flex-start",gap:11,padding:14,borderRadius:18,backgroundColor:color.white,borderWidth:1,borderColor:color.line,marginBottom:12},noteTitle:{fontSize:13,fontWeight:"800",color:color.text,writingDirection:"rtl"},noteText:{fontSize:11,color:color.muted,lineHeight:17,textAlign:"right",writingDirection:"rtl",marginTop:4},peers:{padding:14,borderRadius:18,backgroundColor:color.white,marginBottom:12},peer:{flexDirection:"row",alignItems:"center",gap:12,paddingVertical:12,borderTopWidth:1,borderTopColor:color.line},limits:{padding:14,borderRadius:18,backgroundColor:"#FFF9EF",borderWidth:1,borderColor:"#F0E3CA",gap:7,marginTop:12},limitsTitle:{fontSize:13,fontWeight:"800",color:color.text,textAlign:"right",writingDirection:"rtl"},limit:{fontSize:11,color:"#536170",lineHeight:18,textAlign:"right",writingDirection:"rtl"},footer:{fontSize:10,color:color.muted,textAlign:"center",writingDirection:"rtl",marginTop:14}});
