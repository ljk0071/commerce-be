-- 토스페이먼츠 customerKey. 사용자마다 한 번 만든 UUID를 계속 쓴다. 이메일처럼 추측할 수 있는 값을 쓰지 않는다.
-- 기존 행은 기본값으로 채운다. 새 회원은 애플리케이션이 만든다. 변경 이력에는 남기지 않는다.
alter table users add column customer_key uuid not null default gen_random_uuid();
alter table users add constraint users_customer_key_uk unique (customer_key);

-- 결제 승인 시도와 결과. 토스를 부르기 전에 CONFIRMING으로 먼저 커밋해, 응답을 받기 전에 서버가 죽어도 어떤 paymentKey를 승인하려 했는지 남긴다.
-- 상태: CONFIRMING(승인 중이거나 결과를 모름) → DONE(승인) → CANCELLED(환불), 또는 CONFIRMING → REJECTED(거절)
-- 토스 식별자(payment_key)는 해석하지 않는 대소문자 구분 ASCII 문자열이다.
create table payments (
    id            uuid                        not null,
    order_id      uuid                        not null,
    payment_key   varchar(200)                not null,
    toss_order_id varchar(64)                 not null,
    amount        bigint                      not null,
    status        varchar(20)                 not null,
    method        varchar(50),
    approved_at   timestamp(6) with time zone,
    receipt_url   varchar(2000),
    failure_code  varchar(100),
    version       bigint                      not null,
    created_at    timestamp(6) with time zone not null,
    updated_at    timestamp(6) with time zone not null,
    created_by    uuid,
    updated_by    uuid,
    deleted_at    timestamp(6) with time zone,
    constraint payments_pk primary key (id),
    constraint payments_order_fk foreign key (order_id) references orders (id),
    constraint payments_payment_key_uk unique (payment_key),
    constraint payments_status_ck check (status in ('CONFIRMING', 'DONE', 'REJECTED', 'CANCELLED')),
    constraint payments_amount_ck check (amount >= 0)
);

create index payments_order_idx on payments (order_id);
-- 결과를 모르는 승인을 정리하는 작업이 찾는 행.
create index payments_confirming_idx on payments (created_at) where status = 'CONFIRMING';

create table payments_aud (
    id            uuid     not null,
    rev           bigint   not null,
    revtype       smallint,
    order_id      uuid,
    payment_key   varchar(200),
    toss_order_id varchar(64),
    amount        bigint,
    status        varchar(20),
    method        varchar(50),
    approved_at   timestamp(6) with time zone,
    receipt_url   varchar(2000),
    failure_code  varchar(100),
    created_at    timestamp(6) with time zone,
    updated_at    timestamp(6) with time zone,
    created_by    uuid,
    updated_by    uuid,
    constraint payments_aud_pk primary key (id, rev),
    constraint payments_aud_rev_fk foreign key (rev) references revisions (id)
);
