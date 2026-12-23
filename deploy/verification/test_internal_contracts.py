import json
import unittest

from internal_contracts import check_samples, check_service, inputs
from rules import ROOT, check_module


class InternalContractsTest(unittest.TestCase):
    def test_rejects_single_document_route_grant_and_registration_changes(self):
        for service, field, old, new in (
                ("auth", "doc", "POST` | `/internal/account-blacklist/batch", "GET` | `/internal/account-blacklist/batch"),
                ("auth", "doc", "/internal/account-blacklist/batch", "/internal/account-blacklist/renamed"),
                ("system", "doc", "SCOPE_users.sync", "SCOPE_internal.users.sync"),
                ("auth", "security", "SCOPE_blacklist.read", "SCOPE_accounts.read"),
                ("system", "security", "SCOPE_authorization.read", "SCOPE_internal.authz.read"),
                ("system", "registration", "scope: authorization.read", "scope: authz.read"),
                ("auth", "grants", '"blacklist.read"', '"blacklist.lookup"'),
                ("auth", "providers", '@PostMapping("/batch")', '@GetMapping("/batch")'),
                ("auth", "clients", '@PostExchange("/batch")', '@PostExchange("/changed")'),
                ("system", "clients", 'value = "tenantId"', 'value = "tenant"'),
                ("system", "providers", 'value = "preferredTenantId"', 'value = "preferred"'),
                ("system", "clients", '@GetExchange("/{accountId}")', '@GetExchange("/other")')):
            with self.subTest(service=service, field=field, old=old):
                args = inputs(ROOT, service)
                check_service(**args)
                if isinstance(args[field], list):
                    target, = (i for i, body in enumerate(args[field])
                               if ("/internal/account-blacklist" if service == "auth" else "/internal/authorization") in body)
                    self.assertIn(old, args[field][target])
                    args[field][target] = args[field][target].replace(old, new, 1)
                else:
                    self.assertIn(old, args[field])
                    args[field] = args[field].replace(old, new, 1)
                with self.assertRaises(ValueError):
                    check_service(**args)

    def test_rejects_each_renamed_sample_field(self):
        samples = {p.stem: json.loads(p.read_text()) for p in (ROOT / "docs/contracts/internal").glob("*.json")}
        check_samples(samples)
        for name in ("auth-account-blacklist-batch-request", "auth-account-blacklist-batch-response",
                     "system-authorization-tenant-view"):
            data = samples[name]
            obj = data[0] if isinstance(data, list) else data
            for field in obj:
                altered = dict(obj)
                altered[field + "Changed"] = altered.pop(field)
                with self.subTest(name=name, field=field), self.assertRaises(ValueError):
                    check_samples({**samples, name: [altered] if isinstance(data, list) else altered})

    def test_rejects_missing_or_overstated_module_dependencies(self):
        declaration = 'allowedDependencies = {"userrole::query", "tenant::query"}'
        for row in ("{}", "tenant::query", "tenant::query userrole::query tenant::command"):
            with self.assertRaises(ValueError):
                check_module("file", declaration, f"| `file` | {row} |")
