-- 사용자마다 한 행. setCartItem, removeCartItem, removeCartItems, createOrder가 이 행을 SELECT ... FOR UPDATE로 잠근다(BACKEND_GUIDE "장바구니").
create table carts (
    id         uuid                        not null,
    user_id    uuid                        not null,
    created_at timestamp(6) with time zone not null,
    updated_at timestamp(6) with time zone not null,
    constraint carts_pk primary key (id),
    constraint carts_user_uk unique (user_id),
    constraint carts_user_fk foreign key (user_id) references users (id)
);

-- 장바구니 항목. id 순서가 담은 순서다(id는 UUIDv7이라 만든 시각 순서다). 수량을 바꿔도 행은 그대로라 순서가 유지된다.
-- 수량은 재고를 잡지 않는다. 담아 둔 뒤 재고가 줄어도 quantity는 그대로 둔다.
create table cart_items (
    id         uuid                        not null,
    cart_id    uuid                        not null,
    product_id uuid                        not null,
    quantity   integer                     not null,
    created_at timestamp(6) with time zone not null,
    updated_at timestamp(6) with time zone not null,
    constraint cart_items_pk primary key (id),
    constraint cart_items_product_uk unique (cart_id, product_id),
    constraint cart_items_cart_fk foreign key (cart_id) references carts (id),
    constraint cart_items_product_fk foreign key (product_id) references products (id),
    constraint cart_items_quantity_ck check (quantity >= 1)
);
