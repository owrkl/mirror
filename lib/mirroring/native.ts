import { NativeEventEmitter, NativeModules, Platform } from "react-native";

export type MirrorRole = "sender" | "receiver";
export type MirrorPeer = { name: string; host: string; port: number };
export type MirrorNativeEvent =
  | { type: "peerFound"; peer: MirrorPeer }
  | { type: "peerLost"; name: string }
  | { type: "discovery"; active: boolean; error?: number };

export interface NativeMirrorModule {
  isStreamingReady(): boolean;
  requestScreenCaptureConsent(): Promise<{ granted: boolean; message: string }>;
  startCasting(): Promise<{ message?: string }>;
  startDiscovery(): Promise<{ message?: string }>;
  stopDiscovery(): Promise<void>;
  startReceiver(host: string, port: number): Promise<{ message?: string }>;
  stopSession(): Promise<void>;
}

const nativeMirror = NativeModules.LanMirror as NativeMirrorModule | undefined;
const events = nativeMirror ? new NativeEventEmitter() : null;

export function isNativeMirrorAvailable(): boolean {
  return Platform.OS === "android" && !!nativeMirror &&
    typeof nativeMirror.isStreamingReady === "function" && nativeMirror.isStreamingReady() &&
    typeof nativeMirror.requestScreenCaptureConsent === "function" &&
    typeof nativeMirror.startDiscovery === "function" &&
    typeof nativeMirror.startCasting === "function" &&
    typeof nativeMirror.startReceiver === "function" &&
    typeof nativeMirror.stopSession === "function";
}

export function getNativeMirror(): NativeMirrorModule {
  if (!isNativeMirrorAvailable() || !nativeMirror) throw new Error("وحدة البث المحلية غير متاحة في هذا الإصدار.");
  return nativeMirror;
}

export function subscribeToMirrorEvents(listener: (event: MirrorNativeEvent) => void): () => void {
  if (!events) return () => undefined;
  const subscriptions = [
    events.addListener("onPeerFound", (...args: Object[]) => listener({ type: "peerFound", peer: args[0] as MirrorPeer })),
    events.addListener("onPeerLost", (...args: Object[]) => listener({ type: "peerLost", name: (args[0] as { name: string }).name })),
    events.addListener("onDiscoveryState", (...args: Object[]) => listener({ type: "discovery", ...(args[0] as { active: boolean; error?: number }) })),
  ];
  return () => subscriptions.forEach((subscription) => subscription.remove());
}
