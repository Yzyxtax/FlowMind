<script setup lang="ts">
defineProps<{error:string;loading:boolean;empty?:string;retry?:boolean}>()
defineEmits<{reload:[]}>()
</script>
<template>
  <p v-if="error" role="alert">{{ error }}
    <button v-if="retry" @click="$emit('reload')">重新加载</button>
  </p>
  <div v-else-if="loading || empty" role="status">{{ loading?'加载中…':empty }}</div>
</template>
<style scoped>
div{padding:18px 0;color:var(--muted)}
button{margin-left:12px}
</style>
