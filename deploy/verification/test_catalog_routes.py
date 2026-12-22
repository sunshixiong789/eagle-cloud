"""覆盖专用建档路径的缺失、错绑与发布回退。"""
import unittest
import catalog


class RouteTest(unittest.TestCase):
    def test_registration_channel_mutations_must_fail(self):
        sources = {p: p.read_text() for p in catalog.SERVICES.glob("eagle-*-service/src/main/java/**/*.java")}
        inventory = catalog.INVENTORY.read_text()
        catalog.verify_routes(sources, inventory)
        for name, old, new in [
                ("ProfileRegistrationConsumer", "@Component", "// @Component"),
                ("ProfileRegistrationDlqListener", "@Component", "/* @Component */"),
                ("ProfileRegistrationConsumer", "@Component", '@Component\n@org.springframework.context.annotation.Profile("local")'),
                ("ProfileRegistrationDlqListener", "@Component", '@Component\n@org.springframework.context.annotation.Profile("local")'),
                ("ProfileRegistrationConsumer", None, None),
                ("ProfileRegistrationDlqListener", None, None),
                ("ProfileRegistrationConsumer", "eagle_system_profiles", "eagle_auth_events"),
                ("AccountRegisteredConsumer", "account.registered", "#"),
                ("AccountRegisteredConsumer", "system_account_registered", "other"),
                ("ProfileRegistrationDlqListener", "ProfileRegistrationConsumer.PROFILE_TOPIC", "AccountRegisteredConsumer.TOPIC"),
                ("AuthIntegrationEventPublisher", "eagle_system_profiles", "eagle_auth_events")]:
            changed = sources.copy()
            path = next(p for p in sources if p.stem == name)
            if old is None:
                del changed[path]
            else:
                changed[path] = sources[path].replace(old, new)
            with self.subTest(name=name, field=old), self.assertRaises(ValueError):
                catalog.verify_routes(changed, inventory)
