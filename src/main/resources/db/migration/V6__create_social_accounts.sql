-- 소셜 로그인 계정과 회원의 연결. (제공자, 제공자 사용자 id) 하나가 회원 하나에 묶인다. 계정 연결(같은 이메일 합치기)은 하지 않는다.
create table social_accounts (
    provider   varchar(10)                 not null,
    subject    varchar(255)                not null,
    user_id    bigint                      not null,
    created_at timestamp(6) with time zone not null,
    constraint social_accounts_pk primary key (provider, subject),
    constraint social_accounts_user_fk foreign key (user_id) references users (id),
    constraint social_accounts_provider_ck check (provider in ('google', 'apple', 'naver'))
);

create index social_accounts_user_idx on social_accounts (user_id);
