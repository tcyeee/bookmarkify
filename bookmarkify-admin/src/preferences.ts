import { defineOverridesPreferences } from '@vben/preferences';

/**
 * @description 项目配置文件
 * 只需要覆盖项目中的一部分配置，不需要的配置不用覆盖，会自动使用默认配置
 * !!! 更改配置后请清空缓存，否则可能不生效
 */
export const overridesPreferences = defineOverridesPreferences({
  // overrides
  app: {
    name: import.meta.env.VITE_APP_TITLE,
    // 工作台路由已删除，默认首页指向分析页（核心包默认值仍是 /workspace）
    defaultHomePath: '/analytics',
  },
  copyright: {
    companyName: '书签鸭',
    companySiteLink: 'https://bookmarkify.viii.me',
    date: '2026',
  },
  navigation: {
    // 关闭手风琴模式，允许侧边栏同时展开多个子菜单
    accordion: false,
  },
  tabbar: {
    enable: false,
  },
  widget: {
    fullscreen: false,
    globalSearch: false,
    notification: false,
  },
});
