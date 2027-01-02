import { useQuery, type UseQueryResult } from '@tanstack/react-query';
import { listAllPages } from '../api/entities';
import { API_PATHS } from '../constants/apiPaths';

/** 当前登录用户的申诉。走 /api/appeals/my，不拉全量违法再逐条查申诉。 */
export function useUserAppeals(): UseQueryResult<unknown[], unknown> {
  return useQuery({
    queryKey: ['userAppeals', 'my'],
    queryFn: async (): Promise<unknown[]> => {
      return listAllPages<unknown>(API_PATHS.APPEALS_MY, { page: 1, size: 100 });
    },
  });
}
