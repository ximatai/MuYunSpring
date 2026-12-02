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

const icons = {
  user: UserOutlined,
  app: AppstoreOutlined,
  'fit-screen': Shrink,
  'locate-start': ArrowUpToLine,
  'locate-end': ArrowDownToLine,
  'zoom-in': ZoomInOutlined,
  'zoom-out': ZoomOutOutlined,
  locate: AimOutlined,
  layout: PartitionOutlined,
  fullscreen: FullscreenOutlined,
  'fullscreen-exit': FullscreenExitOutlined,
  language: GlobalOutlined,
  assistant: Sparkles,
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
  'grip-vertical': GripVertical,
  safety: HardHat,
  'menu-collapse': MenuFoldOutlined,
  'menu-expand': MenuUnfoldOutlined,
  minus: MinusOutlined,
  mail: MailOutlined,
  announcement: NotificationOutlined,
  notification: BellOutlined,
  'open-in-new': ExternalLink,
  plus: PlusOutlined,
  pin: Pin,
  'pin-off': PinOff,
  power: PoweroffOutlined,
  'qr-code': QrcodeOutlined,
  reload: ReloadOutlined,
  right: RightOutlined,
  save: SaveOutlined,
  search: SearchOutlined,
  skin: SkinOutlined,
  settings: SettingOutlined,
  swap: SwapOutlined,
  'swap-vertical': SwapOutlined,
} as const;

const lucideIconNames = new Set<UiIconName>([
  'assistant',
  'open-in-new',
  'pin',
  'pin-off',
  'fit-screen',
  'locate-start',
  'locate-end',
]);

const icon = computed(() => icons[props.name]);
const iconRotate = computed(() => (props.name === 'swap-vertical' ? 90 : undefined));
const lucideProps = computed(() =>
  lucideIconNames.has(props.name) ? { size: 16, strokeWidth: 1.8 } : undefined,
);
</script>

<template>
  <component
    :is="icon"
    :class="[
      $attrs.class,
      {
        'ui-icon--lucide': lucideIconNames.has(name),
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
