<script setup>
import OrderEntry from './OrderEntry.vue'
defineProps({ warehouseId: Number })
</script>
<template><OrderEntry kind="sale" :warehouse-id="warehouseId" /></template>
