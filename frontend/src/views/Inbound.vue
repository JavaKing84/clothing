<script setup>
import OrderEntry from './OrderEntry.vue'
defineProps({ warehouseId: Number })
</script>
<template><OrderEntry kind="inbound" :warehouse-id="warehouseId" /></template>
