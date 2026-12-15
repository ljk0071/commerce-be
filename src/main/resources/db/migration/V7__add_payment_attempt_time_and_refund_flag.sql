-- 마지막 승인 시도 시각. 같은 paymentKey로 다시 시도하면 그 시각으로 바뀐다(created_at은 첫 시도 그대로다).
-- 결과를 모르는 승인을 정리하는 작업은 이 시각으로 오래된 시도를 고른다. 막 다시 시도한 승인은 진행 중일 수 있다.
alter table payments add column attempted_at timestamp(6) with time zone;
update payments set attempted_at = created_at;
alter table payments alter column attempted_at set not null;

-- 주문에 쓰이지 않았는데 승인된 결제. 이미 취소되었거나 다른 결제로 끝난 주문의 승인이 뒤늦게 확인된 경우다.
-- 정리 작업이 환불할 때까지(status가 CANCELLED가 될 때까지) 다시 시도한다. 환불한 뒤에도 true로 남아 왜 환불했는지 보여 준다.
-- 지금까지는 취소된 주문의 승인된(DONE) 결제만 이런 결제다.
alter table payments add column refund_required boolean not null default false;
update payments p
set refund_required = true
from orders o
where o.id = p.order_id and p.status = 'DONE' and o.status = 'CANCELLED';

drop index payments_confirming_idx;
create index payments_confirming_idx on payments (attempted_at, id) where status = 'CONFIRMING';
-- 환불을 다시 시도할 결제.
create index payments_refund_required_idx on payments (id) where status = 'DONE' and refund_required;
-- 결제 기한 만료 작업이 (payment_due_at, id) 순서로 넘겨 가며 찾는다.
drop index orders_payment_due_idx;
create index orders_payment_due_idx on orders (payment_due_at, id) where status = 'PENDING_PAYMENT';

alter table payments_aud add column attempted_at timestamp(6) with time zone;
alter table payments_aud add column refund_required boolean;
