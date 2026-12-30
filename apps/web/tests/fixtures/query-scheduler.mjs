// 화면 시험의 act가 기다리는 마이크로태스크에서 조회 결과까지 알린다. 재시도·폴링 타이머는 건드리지 않는다.
import { notifyManager } from "@tanstack/react-query";

notifyManager.setScheduler(queueMicrotask);
