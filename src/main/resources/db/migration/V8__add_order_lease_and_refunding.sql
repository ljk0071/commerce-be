-- 이 주문을 맡은 요청이 끝나야 하는 시각(OrderLeases). 토스를 부르는 동안 행 잠금과 커넥션을 쥐지 않으면서 같은 주문의 결제, 취소, 만료를 하나씩
-- 처리하려고 쓴다. 비어 있거나 지났으면 아무도 맡지 않은 것이다. 엔티티에는 없는 컬럼이라 version과 변경 이력은 바뀌지 않는다.
alter table orders add column leased_until timestamp(6) with time zone;

-- REFUNDING: 주문을 취소하려고 환불을 요청했지만 결과를 아직 모른다. 토스를 부르기 전에 먼저 커밋한다. 환불된 뒤 서버가 멈추거나 커밋이 실패해도
-- 정리 작업이 이 행을 찾아 같은 토스 키로 환불을 확인하고 주문 취소까지 끝낸다.
-- 상태: DONE → REFUNDING → CANCELLED(환불), 토스가 환불을 거절하면 REFUNDING → DONE
alter table payments drop constraint payments_status_ck;
alter table payments add constraint payments_status_ck check (status in ('CONFIRMING', 'DONE', 'REJECTED', 'REFUNDING', 'CANCELLED'));

drop index payments_refund_required_idx;
create index payments_awaiting_refund_idx on payments (id) where status = 'REFUNDING' or (status = 'DONE' and refund_required);
