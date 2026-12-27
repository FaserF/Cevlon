// SPDX-License-Identifier: MIT
// Local CI-safe mirror of @faserf/addon-ui couch/QR/pill-toast primitives
// until the next automated repo-template release publishes > 12.0.4.
export { encodeQrMatrix } from "./QrMatrix";
export { QrJoinStageCard, type QrJoinSeat, type QrJoinStageCardProps } from "./QrJoinStageCard";
export {
  SmartAndroidJoinBanner,
  isAndroidUserAgent,
  type SmartAndroidJoinBannerProps,
} from "./SmartAndroidJoinBanner";
export {
  CouchGuestControllerShell,
  triggerCouchHaptic,
  type CouchControllerRole,
  type CouchGuestControllerShellProps,
} from "./CouchGuestControllerShell";
export {
  PlayGamesPillToast,
  type PillToastKind,
  type PlayGamesPillToastProps,
} from "./PlayGamesPillToast";
