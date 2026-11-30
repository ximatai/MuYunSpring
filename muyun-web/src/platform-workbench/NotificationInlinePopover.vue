<script setup lang="ts">
defineOptions({ inheritAttrs: false });
</script>

<template>
  <div class="notification-inline">
    <div class="notification-inline__trigger"><slot /></div>
    <slot name="content" />
  </div>
</template>

<style scoped>
.notification-inline {
  display: grid;
  justify-items: center;
  gap: 16px;
  padding: 12px 8px;
}

.notification-inline__trigger {
  display: flex;
  justify-content: end;
  width: min(100%, 480px);
  padding-inline-end: 28px;
}
</style>
