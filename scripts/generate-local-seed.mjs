// Writes src/main/resources/db/seed/R__local_seed.sql from the frontend mock server's seed (commerce-fe/mock-server/seed.ts),
// so the local backend shows the same catalog as the mock server.
// Usage: node scripts/generate-local-seed.mjs ../commerce-fe
import { writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { pathToFileURL } from 'node:url';

const fe = resolve(process.argv[2] ?? '../commerce-fe');
const { seed } = await import(pathToFileURL(`${fe}/mock-server/seed.ts`).href);
const db = seed();

const text = (s) => `'${String(s).replaceAll("'", "''")}'`;
const time = (d) => text(d.toISOString());
const rows = (list) => list.join(',\n') + '\n';

let sql = `-- 로컬 프로필 전용 시드(application-local.yaml의 spring.flyway.locations). 운영 DB에는 들어가지 않는다.
-- scripts/generate-local-seed.mjs가 프론트엔드 목 서버의 시드(commerce-fe/mock-server/seed.ts)로 만든다. 손으로 고치지 않는다.
-- 이미 있는 행은 건너뛴다. 처음부터 다시 넣으려면 scripts/reset-local-db.sh를 실행한다.
-- BACKEND_GUIDE "호환성 확인": 사용자 demo@example.com / demo1234!, 카테고리 6개, 상품 120개(재고 1개, 재고가 maxPerOrder 이하인 상품 포함).

create extension if not exists pgcrypto;

insert into categories (id, slug, name, display_order, version, created_at, updated_at)
values
${rows(db.categories.map((c, i) => `    (${c.id}, ${text(c.slug)}, ${text(c.name)}, ${i}, 0, '2026-09-01T01:00:00Z', '2026-09-01T01:00:00Z')`))}on conflict do nothing;

insert into products (id, category_id, brand, name, description, price, list_price, stock_quantity, max_per_order, version, created_at, updated_at)
values
${rows(db.products.map((p) => `    (${p.id}, ${p.category.id}, ${text(p.brand)}, ${text(p.name)}, ${text(p.description)}, ${p.price}, ${p.listPrice ?? 'null'}, ${p.stockQuantity}, ${p.maxPerOrder}, 0, ${time(p.createdAt)}, ${time(p.createdAt)})`))}on conflict do nothing;

insert into product_images (product_id, position, url, alt, width, height)
values
${rows(db.products.flatMap((p) => p.images.map((img, i) => `    (${p.id}, ${i}, ${text(img.url)}, ${text(img.alt)}, ${img.width}, ${img.height})`)))}on conflict do nothing;

insert into users (email, password_hash, password_changed_at, name, version, created_at, updated_at)
select 'demo@example.com', crypt('demo1234!', gen_salt('bf', 10)), current_timestamp, '데모 사용자', 0, current_timestamp, current_timestamp
where not exists (select 1 from users where email = 'demo@example.com' and deleted_at is null);

-- id를 직접 넣었으므로 다음 id가 겹치지 않게 시퀀스를 옮긴다.
select setval(pg_get_serial_sequence('categories', 'id'), (select max(id) from categories));
select setval(pg_get_serial_sequence('products', 'id'), (select max(id) from products));
`;
const out = 'src/main/resources/db/seed/R__local_seed.sql';
writeFileSync(out, sql);
console.log(`wrote ${out}: ${db.categories.length} categories, ${db.products.length} products`);
