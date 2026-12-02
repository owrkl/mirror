import { NativeEventEmitter, NativeModules, Platform } from "react-native";

export type LanMirrorPeer = { name: string; host: string; port: number };
export interface LanMirrorNativeModule {
  isStreamingReady(): boolean;
  requestScreenCaptureConsent(): Promise<{ granted: boolean; message: string }>;
  startCasting(): Promise<{ message?: string }>;
  startDiscovery(): Promise<{ message?: string }>;
  stopDiscovery(): Promise<void>;
  startReceiver(host: string, port: number): Promise<{ message?: string }>;
  stopSession(): Promise<void>;
}
const nativeModule = NativeModules.LanMirror as LanMirrorNativeModule | undefined;
export const lanMirrorEvents = nativeModule ? new NativeEventEmitter() : null;
export function getLanMirrorModule(): LanMirrorNativeModule {
  if (Platform.OS !== "android" || !nativeModule) throw new Error("وحدة مرآة محلية غير متاحة على هذا الجهاز.");
  return nativeModule;
}
export default nativeModule;
