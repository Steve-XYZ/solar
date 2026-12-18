"""Exercise the release gate without signing material or an Android device."""
import runpy
import unittest
from pathlib import Path

gate = runpy.run_path(str(Path(__file__).resolve().parents[1] / "scripts/verify-update.py"))
old = gate["Package"]("com.stevexyz.solarbmsmonitor", 5, ["a" * 64], {"arm64-v8a"}, 26)
new = old._replace(version=6)


class UpdateTests(unittest.TestCase):
    def test_compatible_upgrade(self):
        gate["verify"](old, new)

    def test_java_wrappers_require_native_entry_points(self):
        app = "0010 T Java_crc6488302ad6e9e4df1a_MauiApplication_n_1onCreate"
        activity = "0020 T Java_crc6488302ad6e9e4df1a_MauiAppCompatActivity_n_1onCreate__Landroid_os_Bundle_2"
        activate = "0030 T Java_mono_android_TypeManager_n_1activate"
        gate["verify_symbols"]("\n".join([app, activity, activate]))
        for broken in (activate, app, activity, app.replace(" T ", " U ") + "\n" + activity):
            with self.subTest(symbols=broken), self.assertRaises(ValueError):
                gate["verify_symbols"](broken)

    def test_reject_incompatible_apk(self):
        for bad in [
            new._replace(name="com.other"),
            new._replace(certificates=["b" * 64]),
            new._replace(certificates=[]),
            old,
            old._replace(version=4),
            new._replace(abis={"x86_64"}),
            new._replace(minimum=27),
        ]:
            with self.subTest(candidate=bad), self.assertRaises(ValueError):
                gate["verify"](old, bad)


if __name__ == "__main__":
    unittest.main()
