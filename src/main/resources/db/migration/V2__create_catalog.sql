create table categories (
    id            uuid                        not null,
    slug          varchar(50)                 not null,
    name          varchar(50)                 not null,
    display_order integer                     not null,
    version       bigint                      not null,
    created_at    timestamp(6) with time zone not null,
    updated_at    timestamp(6) with time zone not null,
    created_by    uuid,
    updated_by    uuid,
    deleted_at    timestamp(6) with time zone,
    constraint categories_pk primary key (id),
    constraint categories_slug_ck check (slug ~ '^[a-z0-9-]+$')
);

create unique index categories_slug_uk on categories (slug) where deleted_at is null;

-- 금액은 원 단위 정수다. 할인 중일 때만 list_price(정가)가 있고 price(파는 가격)보다 크다.
-- stock_quantity는 주문이 조건부 UPDATE로만 줄인다. 음수가 되지 않는다.
create table products (
    id             uuid                        not null,
    category_id    uuid                        not null,
    brand          varchar(50)                 not null,
    name           varchar(100)                not null,
    description    text                        not null,
    price          bigint                      not null,
    list_price     bigint,
    stock_quantity integer                     not null,
    max_per_order  integer                     not null,
    version        bigint                      not null,
    created_at     timestamp(6) with time zone not null,
    updated_at     timestamp(6) with time zone not null,
    created_by     uuid,
    updated_by     uuid,
    deleted_at     timestamp(6) with time zone,
    constraint products_pk primary key (id),
    constraint products_category_fk foreign key (category_id) references categories (id),
    constraint products_price_ck check (price >= 0),
    constraint products_list_price_ck check (list_price is null or list_price > price),
    constraint products_stock_quantity_ck check (stock_quantity >= 0),
    constraint products_max_per_order_ck check (max_per_order >= 1)
);

-- 목록 정렬(BACKEND_GUIDE "페이지"). 동점은 항상 id DESC로 가른다.
create index products_newest_idx on products (created_at desc, id desc) where deleted_at is null;
create index products_price_idx on products (price, id desc) where deleted_at is null;
create index products_category_idx on products (category_id) where deleted_at is null;

-- 상품 사진. position 0이 목록의 대표 사진(thumbnail)이다.
create table product_images (
    product_id uuid          not null,
    position   integer       not null,
    url        varchar(2000) not null,
    alt        varchar(200)  not null,
    width      integer       not null,
    height     integer       not null,
    constraint product_images_pk primary key (product_id, position),
    constraint product_images_product_fk foreign key (product_id) references products (id),
    constraint product_images_size_ck check (width >= 1 and height >= 1)
);

create table categories_aud (
    id            uuid     not null,
    rev           bigint   not null,
    revtype       smallint,
    slug          varchar(50),
    name          varchar(50),
    display_order integer,
    created_at    timestamp(6) with time zone,
    updated_at    timestamp(6) with time zone,
    created_by    uuid,
    updated_by    uuid,
    constraint categories_aud_pk primary key (id, rev),
    constraint categories_aud_rev_fk foreign key (rev) references revisions (id)
);

-- products의 변경 이력. 재고(stock_quantity)는 주문마다 바뀌므로 남기지 않는다. 사진도 남기지 않는다.
create table products_aud (
    id            uuid     not null,
    rev           bigint   not null,
    revtype       smallint,
    category_id   uuid,
    brand         varchar(50),
    name          varchar(100),
    description   text,
    price         bigint,
    list_price    bigint,
    max_per_order integer,
    created_at    timestamp(6) with time zone,
    updated_at    timestamp(6) with time zone,
    created_by    uuid,
    updated_by    uuid,
    constraint products_aud_pk primary key (id, rev),
    constraint products_aud_rev_fk foreign key (rev) references revisions (id)
);
