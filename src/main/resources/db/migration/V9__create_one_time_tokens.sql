-- 가입 확인과 비밀번호 재설정 메일의 일회용 토큰(AccountEmails). 테이블과 컬럼 이름은 Spring Security의 JdbcOneTimeTokenService가 정한다.
-- username에는 `용도:이메일(소문자)`이 들어간다. 만료된 행은 JdbcOneTimeTokenService가 한 시간마다 지운다.
create table one_time_tokens (
    token_value varchar(36)                 not null,
    username    varchar(300)                not null,
    expires_at  timestamp(6) with time zone not null,
    constraint one_time_tokens_pk primary key (token_value)
);
