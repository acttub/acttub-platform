"use client";

import { QueryClient, QueryClientProvider, type Query } from "@tanstack/react-query";
import { useState, type ComponentType, type ReactNode } from "react";

import { ApiError, NetworkError } from "../api/v2/errors";
import { isRefreshFailure } from "../auth/refresh";
import { sessionOwner, subscribeAuthChange } from "../auth/token-store";
import { useBrowserValue } from "./use-browser-value";

function retryRead(failures: number, error: Error) {
  if (failures >= 2 || isRefreshFailure(error)) return false;
  return error instanceof NetworkError || (error instanceof ApiError && [502, 503, 504].includes(error.status));
}

// 동의를 닫은 403이나 실패한 토큰 갱신 등을 탭 전환만으로 다시 시작하지 않는다.
function canRefetch({ state: { error } }: Query) {
  if (!error) return true;
  if (isRefreshFailure(error) || error.name === "TimeoutError") return false;
  return !(error instanceof ApiError && error.status >= 400 && error.status < 500);
}

// 조회하는 페이지 안에서만 만든다. 서버 요청끼리, 또는 새로 연 페이지와 앞 페이지가 답을 공유하지 않는다.
export function PageQueries({ children }: { children: ReactNode }) {
  const [client] = useState(() => new QueryClient({
    defaultOptions: {
      queries: {
        staleTime: 60_000,
        gcTime: 0,
        retry: retryRead,
        refetchOnWindowFocus: canRefetch,
        refetchOnReconnect: canRefetch,
      },
      mutations: { retry: false },
    },
  }));
  return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
}

export function withPageQueries<P extends object>(Page: ComponentType<P>) {
  return function QueryPage(props: P) {
    return <PageQueries><Page {...props} /></PageQueries>;
  };
}

// 회원의 답이 있는 화면은 주인이 바뀐 그 렌더에서 캐시와 입력 상태를 함께 버린다. 같은 회원의 토큰 회전은 제외한다.
export function SessionQueries({ children }: { children: ReactNode }) {
  const owner = useBrowserValue(sessionOwner, subscribeAuthChange);
  return <PageQueries key={owner}>{children}</PageQueries>;
}
