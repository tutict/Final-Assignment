import { useCallback, useState, useDeferredValue, useEffect } from 'react';
import {
  useMutation,
  useQuery,
  useQueryClient,
  type UseQueryResult,
} from '@tanstack/react-query';
import { listEntities, postWithIdempotency, getPage } from '../api/entities';
import { entityConfigs } from '../config/entities';
import { API_PATHS } from '../constants/apiPaths';
import { APPEAL_PROCESS_EVENT } from '../utils/workflowPermissions';

const DEFAULT_OFFENSE_LIMIT = 20;
const DEFAULT_APPEAL_PARAMS = { page: 1, size: 50 };

type AppealId = number | string | undefined;
type Appealish = { appealId?: AppealId; offenseId?: AppealId; [key: string]: unknown };

export interface AppealManagementItem extends Appealish {
  offense: Record<string, unknown>;
}

interface ListParams {
  offenseLimit?: number;
  appealParams?: { page?: number; size?: number };
}

const normalizeId = (id: AppealId): AppealId =>
  id === undefined || id === null ? id : String(id);

const normalizeAppealParams = (params: { page?: number; size?: number } = {}) => ({
  page: params.page ?? DEFAULT_APPEAL_PARAMS.page,
  size: params.size ?? DEFAULT_APPEAL_PARAMS.size,
});

const normalizeListParams = ({
  offenseLimit = DEFAULT_OFFENSE_LIMIT,
  appealParams,
}: ListParams = {}): Required<ListParams> & { appealParams: ReturnType<typeof normalizeAppealParams> } => ({
  offenseLimit,
  appealParams: normalizeAppealParams(appealParams),
});

export const appealManagementKeys = {
  all: ['appealManagement'],
  offenses: () => [...appealManagementKeys.all, 'offenses'],
  appeals: () => [...appealManagementKeys.all, 'appeals'],
  listPrefix: () => [...appealManagementKeys.appeals(), 'list'],
  list: (params: ListParams) => [...appealManagementKeys.listPrefix(), normalizeListParams(params)],
  byOffensePrefix: (offenseId: AppealId) => [
    ...appealManagementKeys.appeals(),
    'byOffense',
    normalizeId(offenseId),
  ],
  byOffense: (offenseId: AppealId, params: { page?: number; size?: number }) => [
    ...appealManagementKeys.byOffensePrefix(offenseId),
    normalizeAppealParams(params),
  ],
  detail: (appealId: AppealId) => [...appealManagementKeys.appeals(), 'detail', normalizeId(appealId)],
  workflow: () => [...appealManagementKeys.appeals(), 'workflow'],
};

function resolveAppealIdentity(appealOrId: AppealId | Appealish): Appealish {
  if (appealOrId && typeof appealOrId === 'object') {
    return {
      appealId: appealOrId.appealId,
      offenseId: appealOrId.offenseId,
    };
  }
  return { appealId: appealOrId as AppealId, offenseId: undefined };
}

function invalidateAppealCaches(
  queryClient: ReturnType<typeof useQueryClient>,
  appeal: Appealish
): Promise<unknown[]> {
  const invalidations: Promise<unknown>[] = [
    queryClient.invalidateQueries({ queryKey: appealManagementKeys.listPrefix() }),
    queryClient.invalidateQueries({ queryKey: ['appeals'] }),
  ];

  if (appeal?.appealId) {
    invalidations.push(
      queryClient.invalidateQueries({ queryKey: appealManagementKeys.detail(appeal.appealId) })
    );
  }

  if (appeal?.offenseId) {
    invalidations.push(
      queryClient.invalidateQueries({ queryKey: appealManagementKeys.byOffensePrefix(appeal.offenseId) })
    );
  }

  return Promise.all(invalidations);
}

interface WorkflowVariables extends Appealish {
  event: string;
  reason?: string;
}

export function useAppealManagement(options: { search?: string } = {}) {
  const queryClient = useQueryClient();
  const [page,setPage] = useState(1);
  const size = 50;
  const search = useDeferredValue(options.search || '');
  useEffect(() => setPage(1), [search]);
  const appealsQuery = useQuery({
    queryKey: [...appealManagementKeys.listPrefix(),page,size,search],
    queryFn: () => getPage<AppealManagementItem>(API_PATHS.APPEALS_PAGE,{page,size,search}),
  });
  const workflowMutation = useMutation({
    mutationKey: appealManagementKeys.workflow(),
    mutationFn: ({ appealId, event, reason }: WorkflowVariables) =>
      postWithIdempotency(
        API_PATHS.APPEAL_WORKFLOW_EVENT(appealId as string | number, event),
        reason ? { reason } : {}
      ),
    onSuccess: async (updatedAppeal, variables) => {
      const changedAppeal: Appealish = {
        appealId: variables.appealId,
        offenseId: variables.offenseId,
        ...((updatedAppeal as Appealish) || {}),
      };

      if (changedAppeal.appealId) {
        queryClient.setQueryData(appealManagementKeys.detail(changedAppeal.appealId), changedAppeal);
      }

      await invalidateAppealCaches(queryClient, changedAppeal);
    },
  });

  const triggerWorkflow = useCallback(
    (appealOrId: AppealId | Appealish, event: string, reason?: string): Promise<unknown> => {
      const { appealId, offenseId } = resolveAppealIdentity(appealOrId);
      if (!appealId) return Promise.resolve();
      return workflowMutation.mutateAsync({ appealId, offenseId, event, reason });
    },
    [workflowMutation]
  );

  const reviewThen = useCallback(async (appealOrId: AppealId | Appealish, event: string, reason?: string) => {
    const identity = resolveAppealIdentity(appealOrId);
    const latest = queryClient.getQueryData<Appealish>(appealManagementKeys.detail(identity.appealId as AppealId));
    const state = latest?.processStatus ?? (typeof appealOrId === 'object' ? appealOrId.processStatus : undefined);
    if (state === 'Unprocessed') {
      await triggerWorkflow(appealOrId, 'START_REVIEW');
    }
    return triggerWorkflow(appealOrId,event,reason);
  }, [triggerWorkflow, queryClient]);
  const approve = useCallback(
    (appealOrId: AppealId | Appealish) => reviewThen(appealOrId, APPEAL_PROCESS_EVENT.approve),
    [reviewThen]
  );

  const reject = useCallback(
    (appealOrId: AppealId | Appealish, reason: string) =>
      reviewThen(appealOrId, APPEAL_PROCESS_EVENT.reject, reason),
    [reviewThen]
  );

  return {
    data: appealsQuery.data?.content || [],
    page, setPage, size, total: appealsQuery.data?.total || 0,
    isLoading: appealsQuery.isLoading,
    isFetching: appealsQuery.isFetching,
    isError: appealsQuery.isError,
    error: appealsQuery.error,
    approve,
    reject,
    isUpdating: workflowMutation.isPending,
    refetch: appealsQuery.refetch,
  };
}
