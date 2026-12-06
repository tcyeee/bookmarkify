<script lang="ts" setup>
import type { TokenUserProfilePage } from '#/api/token-users';
import type { UserAdminVO } from '#/api/user-manage';

import { onMounted, ref } from 'vue';

import { Page } from '@vben/common-ui';
import { formatDateTime } from '@vben/utils';

import { ElButton, ElCard, ElEmpty, ElPagination, ElRadioButton, ElRadioGroup } from '#/adapter/element';
import { getTokenUserProfiles } from '#/api/token-users';
import UserDetailDialog from '#/views/user/UserDetailDialog.vue';
import UserIdentityCell from '#/views/user/UserIdentityCell.vue';

const days = ref(30);
const pageSize = 20;
const result = ref<TokenUserProfilePage>();
const loading = ref(true);
const failed = ref(false);
const requestedPage = ref(1);
const selectedUser = ref<UserAdminVO>();
const showDetails = ref(false);
let latestRequest = 0;

async function load(page: number) {
  const request = ++latestRequest;
  requestedPage.value = page;
  loading.value = true;
  failed.value = false;
  try {
    const data = await getTokenUserProfiles(days.value, page, pageSize);
    if (request === latestRequest) result.value = data;
  } catch {
    if (request === latestRequest) failed.value = true;
  } finally {
    if (request === latestRequest) loading.value = false;
  }
}

function openUser(user: UserAdminVO) {
  selectedUser.value = user;
  showDetails.value = true;
}

const metrics = [
  { field: 'users', label: '访问用户', help: '通过令牌校验或成功查询的用户数' },
  { field: 'queryingUsers', label: '查询用户', help: '成功查询过网站信息的用户数' },
  { field: 'queries', label: '成功查询次数', help: '每次成功查询网站信息计一次' },
] as const;

onMounted(() => load(1));
</script>

<template>
  <Page>
    <div class="space-y-4">
      <header class="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 class="text-xl font-semibold">Token 用户画像</h1>
          <p class="mt-1 text-sm text-muted-foreground">当前接入应用为 Obsidian 插件。每位用户的多个令牌合并统计。</p>
        </div>
        <ElRadioGroup v-model="days" aria-label="统计时段" @change="load(1)">
          <ElRadioButton v-for="period in [7, 30, 90]" :key="period" :value="period">近 {{ period }} 天</ElRadioButton>
        </ElRadioGroup>
      </header>

      <div v-if="loading" class="py-12 text-center text-muted-foreground" role="status">正在加载用户画像…</div>
      <ElCard v-else-if="failed" shadow="never">
        <div class="flex items-center justify-center gap-3 py-8" role="alert">
          用户画像加载失败
          <ElButton @click="load(requestedPage)">重试</ElButton>
        </div>
      </ElCard>
      <template v-else-if="result">
        <div class="grid gap-3 sm:grid-cols-3">
          <ElCard v-for="metric in metrics" :key="metric.field" shadow="never">
            <div class="text-sm">{{ metric.label }}</div>
            <div class="my-2 text-3xl font-semibold tabular-nums">{{ result.summary[metric.field].toLocaleString() }}</div>
            <div class="text-xs text-muted-foreground">{{ metric.help }}</div>
          </ElCard>
        </div>
        <ElCard shadow="never">
          <template #header><h2 class="font-semibold">用户明细</h2></template>
          <ElEmpty v-if="!result.records.length" :description="`近 ${days} 天没有令牌访问记录`" />
          <template v-else>
            <div class="overflow-x-auto">
              <table class="profile-table">
                <thead>
                  <tr>
                    <th>用户</th><th>最近访问时间</th><th>成功查询次数</th><th>有查询的天数</th><th>当前令牌数</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="row in result.records" :key="row.uid">
                    <td>
                      <button v-if="row.user" type="button" @click="openUser(row.user)">
                        <UserIdentityCell :user="row.user" />
                      </button>
                      <span v-else>{{ row.uid }}</span>
                    </td>
                    <td>{{ formatDateTime(row.lastAccessAt) }}</td>
                    <td>{{ row.queries.toLocaleString() }}</td>
                    <td>{{ row.queryDays }}</td>
                    <td>{{ row.user?.tokenCount ?? '—' }}</td>
                  </tr>
                </tbody>
              </table>
            </div>
            <ElPagination
              v-if="result.summary.users > pageSize" class="mt-4" layout="total, prev, pager, next"
              :current-page="result.currentPage" :page-size="pageSize" :total="result.summary.users"
              @current-change="load"
            />
          </template>
        </ElCard>
      </template>
    </div>
    <UserDetailDialog v-model="showDetails" :user="selectedUser" />
  </Page>
</template>

<style scoped>
.profile-table {
  width: 100%;
  min-width: 660px;
  border-collapse: collapse;
  font-size: 14px;
  font-variant-numeric: tabular-nums;
}

.profile-table th,
.profile-table td {
  padding: 12px 16px;
  text-align: right;
  white-space: nowrap;
}

.profile-table :is(th, td):nth-child(-n+2) {
  text-align: left;
}

.profile-table th {
  background: var(--el-fill-color-light);
  color: var(--el-text-color-secondary);
  font-weight: 500;
}

.profile-table tbody tr + tr {
  border-top: 1px solid var(--el-border-color-lighter);
}
</style>
