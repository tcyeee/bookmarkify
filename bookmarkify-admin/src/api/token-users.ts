import type { UserAdminVO } from '#/api/user-manage';

import { requestClient } from '#/api/request';

export interface TokenUserProfilePage {
  currentPage: number;
  summary: { users: number; queryingUsers: number; queries: number };
  records: {
    uid: string;
    user?: UserAdminVO | null;
    lastAccessAt: string;
    queries: number;
    queryDays: number;
  }[];
}

export function getTokenUserProfiles(days: number, currentPage: number, pageSize: number) {
  return requestClient.get<TokenUserProfilePage>('/admin/token-users', {
    params: { days, currentPage, pageSize },
  });
}
