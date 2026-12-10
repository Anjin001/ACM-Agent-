<script setup lang="ts">
import LearningPage from '../components/LearningPage.vue'
import { useCoachStore } from '../stores/coach'
import type { AppState } from '../types'

const store = useCoachStore()

function adoptLearning(value: AppState) {
  if (value.username === store.state?.username) store.adopt(value)
}
</script>

<template>
  <LearningPage
    v-if="store.state"
    :state="store.state"
    @update="adoptLearning"
    @route="store.setTopics"
  />
</template>
