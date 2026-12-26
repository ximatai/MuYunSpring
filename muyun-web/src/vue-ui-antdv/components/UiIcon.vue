<script setup lang="ts">
import { computed } from 'vue';
import {
  ArrowDownToLine,
  ArrowUpToLine,
  ExternalLink,
  GripVertical,
  HardHat,
  Pin,
  PinOff,
  Shrink,
  Sparkles,
} from 'lucide-vue-next';
import {
  AppstoreOutlined,
  ZoomInOutlined,
  ZoomOutOutlined,
  AimOutlined,
  PartitionOutlined,
  FullscreenOutlined,
  FullscreenExitOutlined,
  GlobalOutlined,
  BellOutlined,
  MailOutlined,
  NotificationOutlined,
  ClockCircleOutlined,
  CheckOutlined,
  CloseOutlined,
  DeleteOutlined,
  DownloadOutlined,
  DownOutlined,
  UpOutlined,
  EditOutlined,
  ExportOutlined,
  EyeOutlined,
  EyeInvisibleOutlined,
  FilterOutlined,
  LeftOutlined,
  LockOutlined,
  MenuFoldOutlined,
  MenuUnfoldOutlined,
  MinusOutlined,
  QuestionCircleOutlined,
  PlusOutlined,
  PoweroffOutlined,
  QrcodeOutlined,
  ReloadOutlined,
  RightOutlined,
  SaveOutlined,
  SearchOutlined,
  SettingOutlined,
  SkinOutlined,
  SwapOutlined,
  UserOutlined,
} from '@ant-design/icons-vue';

defineOptions({ name: 'UiIcon', inheritAttrs: false });

export type UiIconName =
  | 'app'
  | 'fit-screen'
  | 'locate-start'
  | 'locate-end'
  | 'zoom-in'
  | 'zoom-out'
  | 'locate'
  | 'layout'
  | 'fullscreen'
  | 'fullscreen-exit'
  | 'language'
  | 'assistant'
  | 'check'
  | 'close'
  | 'delete'
  | 'download'
  | 'down'
  | 'up'
  | 'edit'
  | 'export'
  | 'eye'
  | 'eye-off'
  | 'filter'
  | 'help'
  | 'left'
  | 'lock'
  | 'grip-vertical'
  | 'safety'
  | 'menu-collapse'
  | 'menu-expand'
  | 'minus'
  | 'mail'
  | 'announcement'
  | 'notification'
  | 'open-in-new'
  | 'plus'
  | 'pin-off'
  | 'pin'
  | 'power'
  | 'qr-code'
  | 'reload'
  | 'right'
  | 'save'
  | 'clock'
  | 'search'
  | 'skin'
  | 'settings'
  | 'swap'
  | 'swap-vertical'
  | 'user';

const props = defineProps<{
  name: UiIconName;
  decorative?: boolean;
}>();

const lucideIcons = {
  'fit-screen': Shrink,
  'locate-start': ArrowUpToLine,
  'locate-end': ArrowDownToLine,
  assistant: Sparkles,
  'grip-vertical': GripVertical,
  safety: HardHat,
  'open-in-new': ExternalLink,
  pin: Pin,
  'pin-off': PinOff,
} as const;

const icons = {
  ...lucideIcons,
  user: UserOutlined,
  app: AppstoreOutlined,
  'zoom-in': ZoomInOutlined,
  'zoom-out': ZoomOutOutlined,
  locate: AimOutlined,
  layout: PartitionOutlined,
  fullscreen: FullscreenOutlined,
  'fullscreen-exit': FullscreenExitOutlined,
  language: GlobalOutlined,
  check: CheckOutlined,
  close: CloseOutlined,
  delete: DeleteOutlined,
  download: DownloadOutlined,
  down: DownOutlined,
  up: UpOutlined,
  edit: EditOutlined,
  export: ExportOutlined,
  eye: EyeOutlined,
  'eye-off': EyeInvisibleOutlined,
  filter: FilterOutlined,
  help: QuestionCircleOutlined,
  left: LeftOutlined,
  lock: LockOutlined,
  'menu-collapse': MenuFoldOutlined,
  'menu-expand': MenuUnfoldOutlined,
  minus: MinusOutlined,
  mail: MailOutlined,
  announcement: NotificationOutlined,
  notification: BellOutlined,
  plus: PlusOutlined,
  power: PoweroffOutlined,
  'qr-code': QrcodeOutlined,
  reload: ReloadOutlined,
  right: RightOutlined,
  save: SaveOutlined,
  clock: ClockCircleOutlined,
  search: SearchOutlined,
  skin: SkinOutlined,
  settings: SettingOutlined,
  swap: SwapOutlined,
  'swap-vertical': SwapOutlined,
} as const;

const isLucide = computed(() => Object.hasOwn(lucideIcons, props.name));
const icon = computed(() => icons[props.name]);
const iconRotate = computed(() => (props.name === 'swap-vertical' ? 90 : undefined));
const lucideProps = computed(() => (isLucide.value ? { size: 16, strokeWidth: 1.8 } : undefined));
</script>

<template>
  <component
    :is="icon"
    :class="[
      $attrs.class,
      {
        'ui-icon--lucide': isLucide,
      },
    ]"
    :style="$attrs.style"
    :aria-hidden="decorative || undefined"
    :rotate="iconRotate"
    v-bind="lucideProps"
  />
</template>

<style scoped>
.ui-icon--lucide {
  width: 1em;
  height: 1em;
  vertical-align: -0.125em;
}
</style>
