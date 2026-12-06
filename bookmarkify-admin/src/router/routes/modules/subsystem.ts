import type { RouteRecordRaw } from 'vue-router';

const routes: RouteRecordRaw[] = [
  {
    meta: {
      icon: 'lucide:box',
      title: '子系统',
    },
    name: 'Subsystem',
    path: '/subsystem',
    children: [
      {
        name: 'AgentTools',
        path: '/subsystem/agent-tools',
        component: () => import('#/views/subsystem/agent-tools/index.vue'),
        meta: {
          icon: 'carbon:bot',
          title: 'Agent-Tools',
        },
      },
      {
        name: 'TokenUserProfiles',
        path: '/subsystem/token-users',
        component: () => import('#/views/subsystem/token-users/index.vue'),
        meta: {
          icon: 'lucide:users',
          title: 'Token 用户画像',
        },
      },
    ],
  },
];

export default routes;
