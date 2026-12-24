<template>
  <!-- A real viewport: retain the existing routing, responsive styles, sign-in
       and business requests rather than copying the mobile UI into a mock. -->
  <main class="mobile-preview">
    <iframe
      class="mobile-preview__viewport"
      title="朝夕护行移动端演示"
      src="/caregiver/workbench"
    />
  </main>
</template>

<style scoped>
.mobile-preview {
  display: flex;
  justify-content: center;
  width: 100%;
  height: 100vh;
  height: 100dvh;
  overflow: hidden;
  background: #f1f7fa;
}

.mobile-preview__viewport {
  display: block;
  width: 100%;
  max-width: 680px;
  height: 100%;
  border: 0;
  background: #f4f6fa;
}
</style>
