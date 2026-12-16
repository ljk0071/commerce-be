// Writes src/main/resources/db/seed/R__local_seed.sql from the frontend mock server's seed (commerce-fe/mock-server/seed.ts),
// so the local backend shows the same catalog as the mock server.
// Usage: node scripts/generate-local-seed.mjs ../commerce-fe
import { writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { pathToFileURL } from 'node:url';

const fe = resolve(process.argv[2] ?? '../commerce-fe');
const { seed } = await import(pathToFileURL(`${fe}/mock-server/seed.ts`).href);
const db = seed();

// Seed ids are fixed UUIDv7 values so the mock server can use the same ones: the timestamp is the seed epoch
// 2026-09-01T00:00:00Z (01a05a43-fc00), version 7, variant 8, then a kind digit (1 category, 2 product, 3 user) and the
// mock server's number in decimal digits. Example: product 120 is 01a05a43-fc00-7000-8200-000000000120.
// A larger number gives a larger UUID, so "id DESC" breaks ties in the same order as the old numeric ids.
// If the mock server already uses UUID strings, they are kept as they are.
const SEED_EPOCH = Date.parse('2026-09-01T00:00:00Z').toString(16).padStart(12, '0');
const KIND = { category: 1, product: 2, user: 3 };
const uuid = (kind, id) => {
  if (typeof id === 'string') return id;
  if (!Number.isInteger(id) || id < 1 || id > 999_999_999_999) throw new Error(`unexpected ${kind} id ${id}`);
  return `${SEED_EPOCH.slice(0, 8)}-${SEED_EPOCH.slice(8)}-7000-8${KIND[kind]}00-${String(id).padStart(12, '0')}`;
};

const text = (s) => `'${String(s).replaceAll("'", "''")}'`;
const time = (d) => text(d.toISOString());
const rows = (list) => list.join(',\n') + '\n';
const demo = db.users.find((u) => u.email === 'demo@example.com');

let sql = `-- 로컬 프로필 전용 시드(application-local.yaml의 spring.flyway.locations). 운영 DB에는 들어가지 않는다.
-- scripts/generate-local-seed.mjs가 프론트엔드 목 서버의 시드(commerce-fe/mock-server/seed.ts)로 만든다. 손으로 고치지 않는다.
-- 이미 있는 행은 건너뛴다. 처음부터 다시 넣으려면 scripts/reset-local-db.sh를 실행한다.
-- BACKEND_GUIDE "호환성 확인": 사용자 demo@example.com / demo1234!, 카테고리 6개, 상품 120개(재고 1개, 재고가 maxPerOrder 이하인 상품 포함).
-- id는 고정된 UUIDv7이다. 시드 기준 시각(2026-09-01T00:00:00Z) 뒤에 종류(1 카테고리, 2 상품, 3 회원)와 목 서버의 번호를 붙인다.
-- 예 상품 120 = 01a05a43-fc00-7000-8200-000000000120. 만드는 방법은 scripts/generate-local-seed.mjs에 있다.

create extension if not exists pgcrypto;

insert into categories (id, slug, name, display_order, version, created_at, updated_at)
values
${rows(db.categories.map((c, i) => `    (${text(uuid('category', c.id))}, ${text(c.slug)}, ${text(c.name)}, ${i}, 0, '2026-09-01T01:00:00Z', '2026-09-01T01:00:00Z')`))}on conflict do nothing;

insert into products (id, category_id, brand, name, description, price, list_price, stock_quantity, max_per_order, version, created_at, updated_at)
values
${rows(db.products.map((p) => `    (${text(uuid('product', p.id))}, ${text(uuid('category', p.category.id))}, ${text(p.brand)}, ${text(p.name)}, ${text(p.description)}, ${p.price}, ${p.listPrice ?? 'null'}, ${p.stockQuantity}, ${p.maxPerOrder}, 0, ${time(p.createdAt)}, ${time(p.createdAt)})`))}on conflict do nothing;

insert into product_images (product_id, position, url, alt, width, height)
values
${rows(db.products.flatMap((p) => p.images.map((img, i) => `    (${text(uuid('product', p.id))}, ${i}, ${text(img.url)}, ${text(img.alt)}, ${img.width}, ${img.height})`)))}on conflict do nothing;

-- customer_key는 V5의 기본값(gen_random_uuid())으로 채운다. 애플리케이션이 만드는 회원은 UUIDv7이다.
insert into users (id, email, password_hash, password_changed_at, name, version, created_at, updated_at)
select ${text(uuid('user', demo.id))}, 'demo@example.com', crypt('demo1234!', gen_salt('bf', 10)), current_timestamp, '데모 사용자', 0, current_timestamp, current_timestamp
where not exists (select 1 from users where email = 'demo@example.com' and deleted_at is null)
on conflict do nothing;
`;
const out = 'src/main/resources/db/seed/R__local_seed.sql';
writeFileSync(out, sql);
console.log(`wrote ${out}: ${db.categories.length} categories, ${db.products.length} products`);
