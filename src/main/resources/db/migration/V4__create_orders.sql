-- 주문번호(order_number) 뒷자리. 주문번호는 'yyyyMMdd-' 뒤에 이 번호를 6자리 이상으로 채운 값이다(예 20261124-000123).
-- id가 uuid라 id로 번호를 만들 수 없어 따로 센다. 롤백한 주문의 번호는 돌려받지 않는다.
create sequence order_number_seq;

-- 주문. 주문할 때의 상품명, 가격, 사진, 배송비를 복사해 두어 나중에 상품이 바뀌어도 주문 금액은 그대로다.
-- 상태 전이는 BACKEND_GUIDE "주문 상태". payment_due_at은 PENDING_PAYMENT일 때의 결제 기한(만든 시각 + 30분)이다.
create table orders (
    id             uuid                        not null,
    user_id        uuid                        not null,
    order_number   varchar(30)                 not null,
    toss_order_id  varchar(64)                 not null,
    status         varchar(20)                 not null,
    subtotal       bigint                      not null,
    shipping_fee   bigint                      not null,
    total          bigint                      not null,
    recipient      varchar(30)                 not null,
    phone          varchar(13)                 not null,
    postal_code    varchar(5)                  not null,
    address1       varchar(100)                not null,
    address2       varchar(100),
    memo           varchar(100),
    payment_due_at timestamp(6) with time zone not null,
    paid_at        timestamp(6) with time zone,
    cancelled_at   timestamp(6) with time zone,
    version        bigint                      not null,
    created_at     timestamp(6) with time zone not null,
    updated_at     timestamp(6) with time zone not null,
    created_by     uuid,
    updated_by     uuid,
    deleted_at     timestamp(6) with time zone,
    constraint orders_pk primary key (id),
    constraint orders_user_fk foreign key (user_id) references users (id),
    constraint orders_order_number_uk unique (order_number),
    constraint orders_toss_order_id_uk unique (toss_order_id),
    constraint orders_status_ck check (status in ('PENDING_PAYMENT', 'PAID', 'SHIPPED', 'DELIVERED', 'CANCELLED')),
    constraint orders_amount_ck check (subtotal >= 0 and shipping_fee >= 0 and total = subtotal + shipping_fee)
);

-- listOrders: 사용자의 주문을 최신순(created_at desc, id desc)으로.
create index orders_user_newest_idx on orders (user_id, created_at desc, id desc) where deleted_at is null;
-- 결제 기한 만료 작업이 찾는 주문.
create index orders_payment_due_idx on orders (payment_due_at) where status = 'PENDING_PAYMENT';

-- 주문 항목. 주문과 함께 만들고 바꾸지 않는다. position이 장바구니에 담은 순서다.
create table order_lines (
    order_id         uuid          not null,
    position         integer       not null,
    product_id       uuid          not null,
    name             varchar(100)  not null,
    thumbnail_url    varchar(2000) not null,
    thumbnail_alt    varchar(200)  not null,
    thumbnail_width  integer       not null,
    thumbnail_height integer       not null,
    unit_price       bigint        not null,
    quantity         integer       not null,
    constraint order_lines_pk primary key (order_id, position),
    constraint order_lines_order_fk foreign key (order_id) references orders (id),
    constraint order_lines_product_fk foreign key (product_id) references products (id),
    constraint order_lines_unit_price_ck check (unit_price >= 0),
    constraint order_lines_quantity_ck check (quantity >= 1)
);

-- orders의 변경 이력. 상태가 바뀔 때마다 한 행이다. 항목은 바뀌지 않으므로 남기지 않는다.
create table orders_aud (
    id             uuid     not null,
    rev            bigint   not null,
    revtype        smallint,
    user_id        uuid,
    order_number   varchar(30),
    toss_order_id  varchar(64),
    status         varchar(20),
    subtotal       bigint,
    shipping_fee   bigint,
    total          bigint,
    recipient      varchar(30),
    phone          varchar(13),
    postal_code    varchar(5),
    address1       varchar(100),
    address2       varchar(100),
    memo           varchar(100),
    payment_due_at timestamp(6) with time zone,
    paid_at        timestamp(6) with time zone,
    cancelled_at   timestamp(6) with time zone,
    created_at     timestamp(6) with time zone,
    updated_at     timestamp(6) with time zone,
    created_by     uuid,
    updated_by     uuid,
    constraint orders_aud_pk primary key (id, rev),
    constraint orders_aud_rev_fk foreign key (rev) references revisions (id)
);

-- createOrder와 confirmPayment의 Idempotency-Key (BACKEND_GUIDE "주문 생성과 Idempotency-Key"). 키는 사용자별로 유일하다.
-- request_hash는 요청 DTO를 다시 직렬화한 바이트의 SHA-256 16진수다. 행은 24시간 넘게 보관한다.
create table idempotency_record (
    user_id         uuid                     not null,
    idempotency_key uuid                     not null,
    operation       varchar(20)              not null,
    request_hash    char(64)                 not null,
    order_id        uuid,
    created_at      timestamp with time zone not null default now(),
    constraint idempotency_record_pk primary key (user_id, idempotency_key),
    constraint idempotency_record_user_fk foreign key (user_id) references users (id),
    constraint idempotency_record_order_fk foreign key (order_id) references orders (id),
    constraint idempotency_record_operation_ck check (operation in ('CREATE_ORDER', 'CONFIRM_PAYMENT'))
);
