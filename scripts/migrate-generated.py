import os, re

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
GEN = os.path.join(ROOT, "build", "generated", "openapi", "src", "main", "kotlin", "club", "happycupcake", "commerce", "dto")
SRC = os.path.join(ROOT, "src", "main", "kotlin", "club", "happycupcake", "commerce")
BASE_PKG = "club.happycupcake.commerce"

domain_map = {
    "SignupEmailRequest":"auth","EmailTokenRequest":"auth","EmailTokenResponse":"auth","PasswordResetEmailRequest":"auth","PasswordResetRequest":"auth","SignupRequest":"auth","LoginRequest":"auth","OAuthTokenRequest":"auth",
    "AuthResponse":"auth","UserResponse":"auth","OAuthProvider":"auth","OAuthErrorCode":"auth",
    "CategoryResponse":"catalog","ProductSummaryResponse":"catalog","ProductDetailResponse":"catalog",
    "ProductSort":"catalog","StockStatus":"catalog",
    "CartResponse":"cart","CartItemResponse":"cart","SetCartItemRequest":"cart",
    "OrderResponse":"orders","OrderSummaryResponse":"orders","OrderLineResponse":"orders",
    "CreateOrderRequest":"orders","ConfirmPaymentRequest":"orders",
    "PaymentCheckoutResponse":"orders","PaymentSummaryResponse":"orders","ShippingAddress":"orders","ExpectedCartItem":"orders",
    "OrderStatus":"orders",
    "Money":"common","Image":"common","Problem":"common",
    "FieldError":"common","ErrorCode":"common",
}

def to_snake_upper(name):
    return re.sub(r"(?<!^)(?=[A-Z])", "_", name).upper()

def pkg_for_type(t):
    d = domain_map.get(t)
    if not d: return None
    return f"{BASE_PKG}.{d}.controller.dto.request" if t.endswith("Request") else f"{BASE_PKG}.{d}.controller.dto.response"

# Pass 1: collect constraints
domain_constraints = {d: [] for d in set(domain_map.values())}
for fn in sorted(os.listdir(GEN)):
    if not fn.endswith(".kt"):
        continue
    is_constraints = fn.endswith("Constraints.kt")
    if not is_constraints:
        continue
    base = fn[:-len("Constraints.kt")]
    domain = domain_map.get(base)
    if domain is None:
        print("UNMAPPED:", fn)
        continue
    src_text = open(os.path.join(GEN, fn)).read()
    m = re.search(r"object \w+Constraints \{\n(.*?)\n\s*\}", src_text, re.S)
    body = m.group(1).strip() if m else ""
    if not body:
        print("skipped empty constraints:", fn)
        continue
    domain_constraints[domain].append((base, body))
    print("collected constraints", fn, "->", domain)

# write merged constraints files
for domain, items in domain_constraints.items():
    if not items:
        continue
    target_dir = os.path.join(SRC, domain)
    os.makedirs(target_dir, exist_ok=True)
    lines = [f"package {BASE_PKG}.{domain}", "", f"object {domain.capitalize()}Constraints {{"]
    for base, body in items:
        lines.append(f"    object {base} {{")
        for bline in body.splitlines():
            lines.append("        " + bline.strip() if bline.strip() else bline)
        lines.append("    }")
    lines.append("}")
    with open(os.path.join(target_dir, f"{domain.capitalize()}Constraints.kt"), "w") as f:
        f.write("\n".join(lines) + "\n")
    print("wrote merged constraints:", domain)

def tidy(text):
    """Generator output to the project's style: plain type names, no unused imports, no empty bodies or blank
    KDoc lines, one annotation per line with the property on its own line, and a trailing comma on the last
    parameter. Line wrapping is left to the IDE formatter."""
    text = re.sub(r"\bkotlin\.(?:collections\.)?(String|Int|Long|Short|Byte|Boolean|Double|Float|Any|Unit|List|MutableList|Map|MutableMap|Set|MutableSet)\b", r"\1", text)
    text = re.sub(r"[ \t]+$", "", text, flags=re.M)
    text = re.sub(r"\)\s*\{\s*\}\s*$", ")\n", text)
    text = re.sub(r"/\*\*\n \*\n", "/**\n", text)
    text = re.sub(r"^(\s*)(@\S.*?\))\s+(va[lr] \w+\s*:)", r"\1\2\n\1\3", text, flags=re.M)
    # constructor parameters: no blank lines between them, trailing comma after the last one
    def params(m):
        body = re.sub(r"\n\s*\n", "\n", m.group(2).lstrip("\n"))
        body = re.sub(r"(\S)\s*$", r"\1,", body.rstrip()) if not body.rstrip().endswith(",") else body.rstrip()
        return m.group(1) + body + "\n)"
    text = re.sub(r"(data class \w+\(\n)(.*?)\n\)", params, text, flags=re.S)
    # A property outside the schema's required list is left out of the JSON when it is null, as the contract
    # asks of listPrice and discountRate. Required properties that may be null are still written as null.
    if re.search(r'^\s*@get:JsonProperty\("\w+"\)$', text, flags=re.M):
        text = re.sub(r'^(\s*)(@get:JsonProperty\("\w+"\))$', r"\1@get:JsonInclude(JsonInclude.Include.NON_NULL)\n\1\2", text, flags=re.M)
        text = re.sub(r"^(package .*\n)", r"\1import com.fasterxml.jackson.annotation.JsonInclude\n", text, count=1, flags=re.M)
    header, _, rest = text.partition("\n/**") if "\n/**" in text else text.partition("\ndata class")
    imports = re.findall(r"^import ([\w.]+)$", text, flags=re.M)
    body = re.sub(r"^(package|import) .*$", "", text, flags=re.M)
    for imp in imports:
        if not re.search(rf"\b{re.escape(imp.split('.')[-1])}\b", body):
            text = re.sub(rf"^import {re.escape(imp)}\n", "", text, flags=re.M)
    text = re.sub(r"^(package .*\n)\n*(import .*\n)", r"\1\n\2", text, count=1, flags=re.M)
    lines = text.split("\n")
    imps = sorted({l for l in lines if l.startswith("import ")})
    others = [l for l in lines if not l.startswith("import ")]
    if imps:
        i = next(i for i, l in enumerate(others) if l.startswith("package "))
        others = others[: i + 1] + [""] + imps + [l for l in others[i + 1 :]]
    text = "\n".join(others)
    text = re.sub(r"\n{3,}", "\n\n", text)
    return text.rstrip() + "\n"

# Pass 2: migrate DTOs with post-processing
for fn in sorted(os.listdir(GEN)):
    if not fn.endswith(".kt") or fn.endswith("Constraints.kt"):
        continue
    base = fn[:-3]
    domain = domain_map.get(base)
    if domain is None:
        print("UNMAPPED:", fn)
        continue
    src_text = open(os.path.join(GEN, fn)).read()

    subdir = "request" if base.endswith("Request") else "response"
    target_dir = os.path.join(SRC, domain, "controller", "dto", subdir)
    new_pkg = f"{BASE_PKG}.{domain}.controller.dto.{subdir}"
    os.makedirs(target_dir, exist_ok=True)
    src_text = re.sub(r"^package .*$", f"package {new_pkg}", src_text, count=1, flags=re.M)

    src_text = re.sub(r"^import club\.happycupcake\.commerce\.dto\.[A-Za-z0-9_]+\n", "", src_text, flags=re.M)
    src_text = re.sub(r"^import club\.happycupcake\.commerce\.dto\.constraints\.[A-Za-z0-9_]+\n", "", src_text, flags=re.M)

    types = list(domain_map.keys())
    needed = set()
    for t in types:
        if re.search(rf"\b{t}\b", src_text):
            p = pkg_for_type(t)
            if p and p != new_pkg:
                needed.add((t, p))

    constraints_obj = f"{domain.capitalize()}Constraints"
    constraints_pkg = f"{BASE_PKG}.{domain}"
    avail_consts = set()
    cfile = os.path.join(SRC, domain, f"{domain.capitalize()}Constraints.kt")
    if os.path.exists(cfile):
        for cm in re.finditer(r"const val (\w+)", open(cfile).read()):
            avail_consts.add(cm.group(1))

    # post-process annotations
    lines = src_text.splitlines(keepends=True)
    out = []
    buf = []
    for line in lines:
        mfield = re.search(r"\bval\s+(\w+)\s*:", line)
        if mfield:
            field = mfield.group(1)
            field_const = to_snake_upper(field)
            new_buf = []
            for aline in buf:
                def repl_size(m):
                    prefix = m.group(1)
                    inner = m.group(2)
                    def repl_min(mm):
                        for suffix in ("_MIN_ITEMS", "_MIN_LENGTH"):
                            key = f"{field_const}{suffix}"
                            if key in avail_consts:
                                return f"min = {constraints_obj}.{base}.{key}"
                        return mm.group(0)
                    def repl_max(mm):
                        for suffix in ("_MAX_ITEMS", "_MAX_LENGTH"):
                            key = f"{field_const}{suffix}"
                            if key in avail_consts:
                                return f"max = {constraints_obj}.{base}.{key}"
                        return mm.group(0)
                    inner = re.sub(r"min\s*=\s*\d+", repl_min, inner)
                    inner = re.sub(r"max\s*=\s*\d+", repl_max, inner)
                    return prefix + inner + ")"
                aline = re.sub(r"(@\w*:?Size\()([^)]*)\)", repl_size, aline)
                aline = re.sub(r'(@\w*:?Pattern\([^)]*regexp\s*=\s*)"[^"]*"', lambda m: (m.group(1) + f'{constraints_obj}.{base}.{field_const}_PATTERN') if (f'{field_const}_PATTERN' in avail_consts) else m.group(0), aline)
                for ann, suffix in [("Min","MINIMUM"),("Max","MAXIMUM")]:
                    key = f"{field_const}_{suffix}"
                    if key in avail_consts:
                        # handle @Min(N), @Min(value=N), @Min(value = N)
                        aline = re.sub(rf"(@\w*:?{ann}\()value\s*=\s*\d+(\))", rf"\g<1>value = {constraints_obj}.{base}.{key}\2", aline)
                        aline = re.sub(rf"(@\w*:?{ann}\()\d+(\))", rf"\g<1>{constraints_obj}.{base}.{key}\2", aline)
                new_buf.append(aline)
            buf = new_buf
            if any(constraints_obj in l for l in buf):
                needed.add((constraints_obj, constraints_pkg))
            out.extend(buf)
            buf = []
            out.append(line)
            continue
        if re.match(r"\s*@", line):
            buf.append(line)
            continue
        out.extend(buf)
        buf = []
        out.append(line)
    out.extend(buf)

    src_text = "".join(out)

    if needed:
        import_lines = "".join(f"import {p}.{t}\n" for t, p in sorted(needed))
        src_text = re.sub(r"^(package .*\n)", r"\1" + import_lines, src_text, count=1, flags=re.M)

    with open(os.path.join(target_dir, fn), "w") as f:
        f.write(tidy(src_text))
    print("migrated", fn, "->", domain)

print("done")