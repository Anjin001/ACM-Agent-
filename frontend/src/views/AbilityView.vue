<script setup lang="ts">
import { useRouter } from 'vue-router'
import AbilityAssessment from '../components/AbilityAssessment.vue'
import TimedAssessment from '../components/TimedAssessment.vue'
import { useCoachStore } from '../stores/coach'

const store = useCoachStore()
const router = useRouter()
</script>

<template>
  <AbilityAssessment
    v-if="store.state"
    :model="store.profileModel"
    :loading="store.profileLoading"
    :error="store.profileError"
    :demo="store.state.demo"
    @refresh="store.loadProfileModel()"
    @open-plan="router.push('/plan')"
  >
    <TimedAssessment
      :key="store.state.username"
      :problems="store.problemMap"
      :sync-job="store.syncJob"
      :ready="store.canAssess"
      @sync="store.syncCf('incremental', () => router.push('/cf'))"
    />
  </AbilityAssessment>
</template>
