#!/usr/bin/env python3
"""Deterministically generates DSHarnessGo.xcodeproj (App + XCUITest) for Xcode 16–27 (iOS 18+ / iOS 26+ Liquid Glass)."""
import hashlib
from pathlib import Path

IOS = Path(__file__).resolve().parent.parent
PROJ = IOS / "DSHarnessGo.xcodeproj"
PROJ.mkdir(parents=True, exist_ok=True)
(PROJ / "xcshareddata" / "xcschemes").mkdir(parents=True, exist_ok=True)

def uid(seed: str) -> str:
    return hashlib.sha1(seed.encode()).hexdigest()[:24].upper()

swift_files = sorted(p.relative_to(IOS).as_posix() for p in (IOS / "App").rglob("*.swift"))
unit_test_files = sorted(p.relative_to(IOS).as_posix() for p in (IOS / "AppTests").rglob("*.swift")) if (IOS / "AppTests").exists() else []
ui_test_files = sorted(p.relative_to(IOS).as_posix() for p in (IOS / "UITests").rglob("*.swift"))

file_refs = []
build_files = []
sources_phase_ids = []
resources_phase_ids = []
group_children = []
unittest_sources_ids = []
unittest_group_children = []
uitest_sources_ids = []
uitest_group_children = []

for rel in swift_files:
    fref = uid(f"fref:{rel}")
    bfile = uid(f"bfile:{rel}")
    name = Path(rel).name
    file_refs.append(f'\t\t{fref} /* {name} */ = {{isa = PBXFileReference; lastKnownFileType = sourcecode.swift; path = "{rel}"; sourceTree = "<group>"; }};')
    build_files.append(f'\t\t{bfile} /* {name} in Sources */ = {{isa = PBXBuildFile; fileRef = {fref} /* {name} */; }};')
    sources_phase_ids.append(f'\t\t\t\t{bfile} /* {name} in Sources */,')
    group_children.append(f'\t\t\t\t{fref} /* {name} */,')

for rel in unit_test_files:
    fref = uid(f"fref:{rel}")
    bfile = uid(f"bfile:{rel}")
    name = Path(rel).name
    file_refs.append(f'\t\t{fref} /* {name} */ = {{isa = PBXFileReference; lastKnownFileType = sourcecode.swift; path = "{rel}"; sourceTree = "<group>"; }};')
    build_files.append(f'\t\t{bfile} /* {name} in Sources */ = {{isa = PBXBuildFile; fileRef = {fref} /* {name} */; }};')
    unittest_sources_ids.append(f'\t\t\t\t{bfile} /* {name} in Sources */,')
    unittest_group_children.append(f'\t\t\t\t{fref} /* {name} */,')

for rel in ui_test_files:
    fref = uid(f"fref:{rel}")
    bfile = uid(f"bfile:{rel}")
    name = Path(rel).name
    file_refs.append(f'\t\t{fref} /* {name} */ = {{isa = PBXFileReference; lastKnownFileType = sourcecode.swift; path = "{rel}"; sourceTree = "<group>"; }};')
    build_files.append(f'\t\t{bfile} /* {name} in Sources */ = {{isa = PBXBuildFile; fileRef = {fref} /* {name} */; }};')
    uitest_sources_ids.append(f'\t\t\t\t{bfile} /* {name} in Sources */,')
    uitest_group_children.append(f'\t\t\t\t{fref} /* {name} */,')

assets_fref = uid("fref:App/Assets.xcassets")
assets_bfile = uid("bfile:App/Assets.xcassets")
file_refs.append(f'\t\t{assets_fref} /* Assets.xcassets */ = {{isa = PBXFileReference; lastKnownFileType = folder.assetcatalog; path = "App/Assets.xcassets"; sourceTree = "<group>"; }};')
build_files.append(f'\t\t{assets_bfile} /* Assets.xcassets in Resources */ = {{isa = PBXBuildFile; fileRef = {assets_fref} /* Assets.xcassets */; }};')
resources_phase_ids.append(f'\t\t\t\t{assets_bfile} /* Assets.xcassets in Resources */,')
group_children.append(f'\t\t\t\t{assets_fref} /* Assets.xcassets */,')

for res_rel, res_label in [("App/Resources/Pets", "Pets"), ("App/Resources/Marketplace", "Marketplace"), ("App/Resources/Voice", "Voice")]:
    if not (IOS / res_rel).exists():
        continue
    fref = uid(f"fref:{res_rel}")
    bfile = uid(f"bfile:{res_rel}")
    file_refs.append(f'\t\t{fref} /* {res_label} */ = {{isa = PBXFileReference; lastKnownFileType = folder; path = "{res_rel}"; sourceTree = "<group>"; }};')
    build_files.append(f'\t\t{bfile} /* {res_label} in Resources */ = {{isa = PBXBuildFile; fileRef = {fref} /* {res_label} */; }};')
    resources_phase_ids.append(f'\t\t\t\t{bfile} /* {res_label} in Resources */,')
    group_children.append(f'\t\t\t\t{fref} /* {res_label} */,')

privacy_rel = "App/PrivacyInfo.xcprivacy"
if (IOS / privacy_rel).exists():
    priv_fref = uid(f"fref:{privacy_rel}")
    priv_bfile = uid(f"bfile:{privacy_rel}")
    file_refs.append(f'\t\t{priv_fref} /* PrivacyInfo.xcprivacy */ = {{isa = PBXFileReference; lastKnownFileType = text.xml; path = "{privacy_rel}"; sourceTree = "<group>"; }};')
    build_files.append(f'\t\t{priv_bfile} /* PrivacyInfo.xcprivacy in Resources */ = {{isa = PBXBuildFile; fileRef = {priv_fref} /* PrivacyInfo.xcprivacy */; }};')
    resources_phase_ids.append(f'\t\t\t\t{priv_bfile} /* PrivacyInfo.xcprivacy in Resources */,')
    group_children.append(f'\t\t\t\t{priv_fref} /* PrivacyInfo.xcprivacy */,')

# Native on-device neural voice XCFrameworks (auto-linked when present under iosApp/Frameworks/)
# - XCFrameworks with both device + simulator slices are linked directly in PBXFrameworksBuildPhase.
# - Device-only XCFrameworks (ios-arm64 only, such as sherpa-onnx & OmniVoice Metal) are linked and
#   embedded strictly under [sdk=iphoneos*] so both real iPhone hardware AND iOS Simulator build cleanly!
frameworks_phase_ids = []
embed_frameworks_ids = []
frameworks_group_children = []
device_only_framework_search_paths = []
device_only_ldflags = []
device_only_embed_paths = []
native_xcframeworks = [
    ("Frameworks/sherpa-onnx.xcframework", "sherpa-onnx.xcframework", False, "SherpaOnnxC"),
    ("Frameworks/onnxruntime.xcframework", "onnxruntime.xcframework", False, "onnxruntime"),
    ("Frameworks/OmniVoice.xcframework", "OmniVoice.xcframework", True, "OmniVoice"),
]
for fw_rel, fw_name, should_embed, module_name in native_xcframeworks:
    fw_path = IOS / fw_rel
    if not fw_path.exists():
        continue
    has_simulator_slice = any("simulator" in child.name.lower() for child in fw_path.iterdir() if child.is_dir())
    fw_fref = uid(f"fref:{fw_rel}")
    file_refs.append(f'\t\t{fw_fref} /* {fw_name} */ = {{isa = PBXFileReference; lastKnownFileType = wrapper.xcframework; path = "{fw_rel}"; sourceTree = "<group>"; }};')
    frameworks_group_children.append(f'\t\t\t\t{fw_fref} /* {fw_name} */,')
    if has_simulator_slice:
        fw_link_bfile = uid(f"bfile:link:{fw_rel}")
        build_files.append(f'\t\t{fw_link_bfile} /* {fw_name} in Frameworks */ = {{isa = PBXBuildFile; fileRef = {fw_fref} /* {fw_name} */; }};')
        frameworks_phase_ids.append(f'\t\t\t\t{fw_link_bfile} /* {fw_name} in Frameworks */,')
        if should_embed:
            fw_embed_bfile = uid(f"bfile:embed:{fw_rel}")
            build_files.append(f'\t\t{fw_embed_bfile} /* {fw_name} in Embed Frameworks */ = {{isa = PBXBuildFile; fileRef = {fw_fref} /* {fw_name} */; settings = {{ATTRIBUTES = (CodeSignOnCopy, RemoveHeadersOnCopy, ); }}; }};')
            embed_frameworks_ids.append(f'\t\t\t\t{fw_embed_bfile} /* {fw_name} in Embed Frameworks */,')
    else:
        device_only_framework_search_paths.append(f'"$(PROJECT_DIR)/{fw_rel}/ios-arm64"')
        device_only_ldflags.extend(['"-framework"', module_name])
        if should_embed:
            device_only_embed_paths.append(f"{fw_rel}/ios-arm64/{module_name}.framework")

info_fref = uid("fref:App/Info.plist")
file_refs.append(f'\t\t{info_fref} /* Info.plist */ = {{isa = PBXFileReference; lastKnownFileType = text.plist.xml; path = "App/Info.plist"; sourceTree = "<group>"; }};')
group_children.append(f'\t\t\t\t{info_fref} /* Info.plist */,')
entitlements_fref = uid("fref:App/DSHarnessGo.entitlements")
file_refs.append(f'\t\t{entitlements_fref} /* DSHarnessGo.entitlements */ = {{isa = PBXFileReference; lastKnownFileType = text.plist.entitlements; path = "App/DSHarnessGo.entitlements"; sourceTree = "<group>"; }};')
group_children.append(f'\t\t\t\t{entitlements_fref} /* DSHarnessGo.entitlements */,')

product_ref = uid("product:DSHarnessGo.app")
unittest_product_ref = uid("product:DSHarnessGoTests.xctest")
uitest_product_ref = uid("product:DSHarnessGoUITests.xctest")
file_refs.append(f'\t\t{product_ref} /* DSHarnessGo.app */ = {{isa = PBXFileReference; explicitFileType = wrapper.application; includeInIndex = 0; path = DSHarnessGo.app; sourceTree = BUILT_PRODUCTS_DIR; }};')
file_refs.append(f'\t\t{unittest_product_ref} /* DSHarnessGoTests.xctest */ = {{isa = PBXFileReference; explicitFileType = wrapper.cfbundle; includeInIndex = 0; path = DSHarnessGoTests.xctest; sourceTree = BUILT_PRODUCTS_DIR; }};')
file_refs.append(f'\t\t{uitest_product_ref} /* DSHarnessGoUITests.xctest */ = {{isa = PBXFileReference; explicitFileType = wrapper.cfbundle; includeInIndex = 0; path = DSHarnessGoUITests.xctest; sourceTree = BUILT_PRODUCTS_DIR; }};')

pkg_ref = uid("pkg:local-core")
pkg_prod = uid("pkgprod:DSHarnessCore")
pkg_bfile = uid("bfile:DSHarnessCore")
unittest_pkg_prod = uid("pkgprod:DSHarnessCore:tests")
unittest_pkg_bfile = uid("bfile:DSHarnessCore:tests")
build_files.append(f'\t\t{pkg_bfile} /* DSHarnessCore in Frameworks */ = {{isa = PBXBuildFile; productRef = {pkg_prod} /* DSHarnessCore */; }};')
build_files.append(f'\t\t{unittest_pkg_bfile} /* DSHarnessCore in Frameworks */ = {{isa = PBXBuildFile; productRef = {unittest_pkg_prod} /* DSHarnessCore */; }};')

root_group = uid("group:root")
app_group = uid("group:App")
frameworks_group = uid("group:Frameworks")
unittest_group = uid("group:AppTests")
uitest_group = uid("group:UITests")
products_group = uid("group:Products")
target_id = uid("target:DSHarnessGo")
unittest_target_id = uid("target:DSHarnessGoTests")
uitest_target_id = uid("target:DSHarnessGoUITests")
unittest_dep_id = uid("dep:unittest-app")
unittest_proxy_id = uid("proxy:unittest-app")
uitest_dep_id = uid("dep:uitest-app")
uitest_proxy_id = uid("proxy:uitest-app")
sources_phase = uid("phase:sources")
frameworks_phase = uid("phase:frameworks")
resources_phase = uid("phase:resources")
embed_frameworks_phase = uid("phase:embed-frameworks")
device_embed_script_phase = uid("phase:device-embed-frameworks")
unittest_sources_phase = uid("phase:unittest-sources")
unittest_frameworks_phase = uid("phase:unittest-frameworks")
uitest_sources_phase = uid("phase:uitest-sources")

device_embed_shell = ""
if device_only_embed_paths:
    copy_lines = []
    for rel_fw in device_only_embed_paths:
        fw_base = Path(rel_fw).name
        copy_lines.append(
            f'if [ -d "$PROJECT_DIR/{rel_fw}" ]; then rm -rf "$DEST/{fw_base}" && ditto "$PROJECT_DIR/{rel_fw}" "$DEST/{fw_base}" && rm -rf "$DEST/{fw_base}/Headers" "$DEST/{fw_base}/PrivateHeaders" "$DEST/{fw_base}/Modules" && if [ -n "$EXPANDED_CODE_SIGN_IDENTITY" ] && [ "$CODE_SIGNING_ALLOWED" != "NO" ]; then codesign --force --sign "$EXPANDED_CODE_SIGN_IDENTITY" --preserve-metadata=identifier,entitlements --timestamp=none "$DEST/{fw_base}"; fi; fi'
        )
    device_embed_shell = 'if [ "$PLATFORM_NAME" = "iphoneos" ]; then\\n  DEST="$TARGET_BUILD_DIR/$FRAMEWORKS_FOLDER_PATH"\\n  mkdir -p "$DEST"\\n  ' + '\\n  '.join(copy_lines) + '\\nfi\\n'
    device_embed_shell = device_embed_shell.replace('"', '\\"')

device_sdk_settings_block = ""
if device_only_framework_search_paths:
    fsp_entries = ",\n".join(f"\t\t\t\t\t{p}" for p in ['"$(inherited)"', '"$(PROJECT_DIR)/Frameworks"'] + device_only_framework_search_paths)
    ld_entries = ",\n".join(f"\t\t\t\t\t{f}" for f in ['"$(inherited)"', '"-lc++"', '"-framework"', 'Accelerate', '"-framework"', 'Metal', '"-framework"', 'MetalKit', '"-framework"', 'CoreAudio', '"-framework"', 'AudioToolbox'] + device_only_ldflags)
    device_sdk_settings_block = f'''\t\t\t\t"FRAMEWORK_SEARCH_PATHS[sdk=iphoneos*]" = (
{fsp_entries},
\t\t\t\t);
\t\t\t\t"OTHER_LDFLAGS[sdk=iphoneos*]" = (
{ld_entries},
\t\t\t\t);
'''
uitest_frameworks_phase = uid("phase:uitest-frameworks")
proj_id = uid("project:DSHarnessGo")
proj_cfg_list = uid("cfglist:project")
target_cfg_list = uid("cfglist:target")
unittest_cfg_list = uid("cfglist:unittest")
uitest_cfg_list = uid("cfglist:uitest")
proj_debug = uid("cfg:proj:debug")
proj_release = uid("cfg:proj:release")
tgt_debug = uid("cfg:tgt:debug")
tgt_release = uid("cfg:tgt:release")
unittest_debug = uid("cfg:unittest:debug")
unittest_release = uid("cfg:unittest:release")
uitest_debug = uid("cfg:uitest:debug")
uitest_release = uid("cfg:uitest:release")

proj_appstore = uid("cfg:proj:appstore")

def proj_configuration(config_id, name):
    return f"""		{config_id} /* {name} */ = {{
			isa = XCBuildConfiguration;
			buildSettings = {{
				ALWAYS_SEARCH_USER_PATHS = NO;
				CLANG_ENABLE_MODULES = YES;
				ENABLE_NS_ASSERTIONS = NO;
				ENABLE_STRICT_OBJC_MSGSEND = YES;
				IPHONEOS_DEPLOYMENT_TARGET = 18.0;
				SDKROOT = iphoneos;
				SWIFT_COMPILATION_MODE = wholemodule;
				SWIFT_OPTIMIZATION_LEVEL = "-O";
				SWIFT_VERSION = 6.0;
				VALIDATE_PRODUCT = YES;
			}};
			name = {name};
		}};"""

tgt_appstore = uid("cfg:tgt:appstore")

def tgt_configuration(config_id, name):
    conditions = 'SWIFT_ACTIVE_COMPILATION_CONDITIONS = "APPSTORE $(inherited)";\n\t\t\t\t' if name == "AppStore" else ""
    return f"""		{config_id} /* {name} */ = {{
			isa = XCBuildConfiguration;
			buildSettings = {{
				ASSETCATALOG_COMPILER_APPICON_NAME = AppIcon;
				ASSETCATALOG_COMPILER_INCLUDE_ALL_APPICON_ASSETS = YES;
				CODE_SIGN_STYLE = Automatic;
				CURRENT_PROJECT_VERSION = 10303;
				DEVELOPMENT_TEAM = X942FW8YX4;
				FRAMEWORK_SEARCH_PATHS = (
					"$(inherited)",
					"$(PROJECT_DIR)/Frameworks",
				);
{device_sdk_settings_block}				GENERATE_INFOPLIST_FILE = NO;
				CODE_SIGN_ENTITLEMENTS = App/DSHarnessGo.entitlements;
				INFOPLIST_FILE = App/Info.plist;
				IPHONEOS_DEPLOYMENT_TARGET = 18.0;
				LD_RUNPATH_SEARCH_PATHS = (
					"$(inherited)",
					"@executable_path/Frameworks",
				);
				MARKETING_VERSION = 1.3.2;
				OTHER_LDFLAGS = (
					"$(inherited)",
					"-lc++",
					"-framework",
					Accelerate,
					"-framework",
					Metal,
					"-framework",
					MetalKit,
					"-framework",
					CoreAudio,
					"-framework",
					AudioToolbox,
				);
				PRODUCT_BUNDLE_IDENTIFIER = top.dsharnessgo.ios;
				PRODUCT_NAME = DSHarnessGo;
				SUPPORTED_PLATFORMS = "iphoneos iphonesimulator";
				SUPPORTS_MACCATALYST = NO;
				SWIFT_EMIT_LOC_STRINGS = YES;
				{conditions}SWIFT_VERSION = 6.0;
				TARGETED_DEVICE_FAMILY = "1,2";
			}};
			name = {name};
		}};"""

unittest_appstore = uid("cfg:unittest:appstore")

def unittest_configuration(config_id, name):
    return f"""		{config_id} /* {name} */ = {{
			isa = XCBuildConfiguration;
			buildSettings = {{
				BUNDLE_LOADER = "$(TEST_HOST)";
				CODE_SIGN_STYLE = Automatic;
				CURRENT_PROJECT_VERSION = 1;
				DEVELOPMENT_TEAM = X942FW8YX4;
				FRAMEWORK_SEARCH_PATHS = (
					"$(inherited)",
					"$(PROJECT_DIR)/Frameworks",
				);
{device_sdk_settings_block}				GENERATE_INFOPLIST_FILE = YES;
				IPHONEOS_DEPLOYMENT_TARGET = 18.0;
				MARKETING_VERSION = 1.3.2;
				PRODUCT_BUNDLE_IDENTIFIER = top.dsharnessgo.ios.tests;
				PRODUCT_NAME = "$(TARGET_NAME)";
				SUPPORTED_PLATFORMS = "iphoneos iphonesimulator";
				SWIFT_VERSION = 6.0;
				TARGETED_DEVICE_FAMILY = "1,2";
				TEST_HOST = "$(BUILT_PRODUCTS_DIR)/DSHarnessGo.app/$(BUNDLE_EXECUTABLE_FOLDER_PATH)/DSHarnessGo";
			}};
			name = {name};
		}};"""

uitest_appstore = uid("cfg:uitest:appstore")

def uitest_configuration(config_id, name):
    return f"""		{config_id} /* {name} */ = {{
			isa = XCBuildConfiguration;
			buildSettings = {{
				CODE_SIGN_STYLE = Automatic;
				CURRENT_PROJECT_VERSION = 1;
				DEVELOPMENT_TEAM = X942FW8YX4;
				GENERATE_INFOPLIST_FILE = YES;
				IPHONEOS_DEPLOYMENT_TARGET = 18.0;
				MARKETING_VERSION = 1.3.2;
				PRODUCT_BUNDLE_IDENTIFIER = top.dsharnessgo.ios.uitests;
				PRODUCT_NAME = "$(TARGET_NAME)";
				SUPPORTED_PLATFORMS = "iphoneos iphonesimulator";
				SWIFT_VERSION = 6.0;
				TARGETED_DEVICE_FAMILY = "1,2";
				TEST_TARGET_NAME = DSHarnessGo;
			}};
			name = {name};
		}};"""

pbxproj = f"""// !$*UTF8*$!
{{
	archiveVersion = 1;
	classes = {{
	}};
	objectVersion = 56;
	objects = {{

/* Begin PBXBuildFile section */
{chr(10).join(build_files)}
/* End PBXBuildFile section */

/* Begin PBXContainerItemProxy section */
		{unittest_proxy_id} /* PBXContainerItemProxy */ = {{
			isa = PBXContainerItemProxy;
			containerPortal = {proj_id} /* Project object */;
			proxyType = 1;
			remoteGlobalIDString = {target_id};
			remoteInfo = DSHarnessGo;
		}};
		{uitest_proxy_id} /* PBXContainerItemProxy */ = {{
			isa = PBXContainerItemProxy;
			containerPortal = {proj_id} /* Project object */;
			proxyType = 1;
			remoteGlobalIDString = {target_id};
			remoteInfo = DSHarnessGo;
		}};
/* End PBXContainerItemProxy section */

/* Begin PBXCopyFilesBuildPhase section */
		{embed_frameworks_phase} /* Embed Frameworks */ = {{
			isa = PBXCopyFilesBuildPhase;
			buildActionMask = 2147483647;
			dstPath = "";
			dstSubfolderSpec = 10;
			files = (
{chr(10).join(embed_frameworks_ids)}
			);
			name = "Embed Frameworks";
			runOnlyForDeploymentPostprocessing = 0;
		}};
/* End PBXCopyFilesBuildPhase section */

/* Begin PBXFileReference section */
{chr(10).join(file_refs)}
/* End PBXFileReference section */

/* Begin PBXFrameworksBuildPhase section */
		{frameworks_phase} /* Frameworks */ = {{
			isa = PBXFrameworksBuildPhase;
			buildActionMask = 2147483647;
			files = (
				{pkg_bfile} /* DSHarnessCore in Frameworks */,
{chr(10).join(frameworks_phase_ids)}
			);
			runOnlyForDeploymentPostprocessing = 0;
		}};
		{unittest_frameworks_phase} /* Frameworks */ = {{
			isa = PBXFrameworksBuildPhase;
			buildActionMask = 2147483647;
			files = (
				{unittest_pkg_bfile} /* DSHarnessCore in Frameworks */,
			);
			runOnlyForDeploymentPostprocessing = 0;
		}};
		{uitest_frameworks_phase} /* Frameworks */ = {{
			isa = PBXFrameworksBuildPhase;
			buildActionMask = 2147483647;
			files = (
			);
			runOnlyForDeploymentPostprocessing = 0;
		}};
/* End PBXFrameworksBuildPhase section */

/* Begin PBXGroup section */
		{root_group} = {{
			isa = PBXGroup;
			children = (
				{app_group} /* App */,
				{frameworks_group} /* Frameworks */,
				{unittest_group} /* AppTests */,
				{uitest_group} /* UITests */,
				{products_group} /* Products */,
			);
			sourceTree = "<group>";
		}};
		{frameworks_group} /* Frameworks */ = {{
			isa = PBXGroup;
			children = (
{chr(10).join(frameworks_group_children)}
			);
			name = Frameworks;
			sourceTree = "<group>";
		}};
		{app_group} /* App */ = {{
			isa = PBXGroup;
			children = (
{chr(10).join(group_children)}
			);
			name = App;
			sourceTree = "<group>";
		}};
		{unittest_group} /* AppTests */ = {{
			isa = PBXGroup;
			children = (
{chr(10).join(unittest_group_children)}
			);
			name = AppTests;
			sourceTree = "<group>";
		}};
		{uitest_group} /* UITests */ = {{
			isa = PBXGroup;
			children = (
{chr(10).join(uitest_group_children)}
			);
			name = UITests;
			sourceTree = "<group>";
		}};
		{products_group} /* Products */ = {{
			isa = PBXGroup;
			children = (
				{product_ref} /* DSHarnessGo.app */,
				{unittest_product_ref} /* DSHarnessGoTests.xctest */,
				{uitest_product_ref} /* DSHarnessGoUITests.xctest */,
			);
			name = Products;
			sourceTree = "<group>";
		}};
/* End PBXGroup section */

/* Begin PBXNativeTarget section */
		{target_id} /* DSHarnessGo */ = {{
			isa = PBXNativeTarget;
			buildConfigurationList = {target_cfg_list} /* Build configuration list for PBXNativeTarget "DSHarnessGo" */;
			buildPhases = (
				{sources_phase} /* Sources */,
				{frameworks_phase} /* Frameworks */,
				{resources_phase} /* Resources */,
				{embed_frameworks_phase} /* Embed Frameworks */,
				{device_embed_script_phase} /* Embed Device-Only Frameworks */,
			);
			buildRules = (
			);
			dependencies = (
			);
			name = DSHarnessGo;
			packageProductDependencies = (
				{pkg_prod} /* DSHarnessCore */,
			);
			productName = DSHarnessGo;
			productReference = {product_ref} /* DSHarnessGo.app */;
			productType = "com.apple.product-type.application";
		}};
		{unittest_target_id} /* DSHarnessGoTests */ = {{
			isa = PBXNativeTarget;
			buildConfigurationList = {unittest_cfg_list} /* Build configuration list for PBXNativeTarget "DSHarnessGoTests" */;
			buildPhases = (
				{unittest_sources_phase} /* Sources */,
				{unittest_frameworks_phase} /* Frameworks */,
			);
			buildRules = (
			);
			dependencies = (
				{unittest_dep_id} /* PBXTargetDependency */,
			);
			name = DSHarnessGoTests;
			packageProductDependencies = (
				{unittest_pkg_prod} /* DSHarnessCore */,
			);
			productName = DSHarnessGoTests;
			productReference = {unittest_product_ref} /* DSHarnessGoTests.xctest */;
			productType = "com.apple.product-type.bundle.unit-test";
		}};
		{uitest_target_id} /* DSHarnessGoUITests */ = {{
			isa = PBXNativeTarget;
			buildConfigurationList = {uitest_cfg_list} /* Build configuration list for PBXNativeTarget "DSHarnessGoUITests" */;
			buildPhases = (
				{uitest_sources_phase} /* Sources */,
				{uitest_frameworks_phase} /* Frameworks */,
			);
			buildRules = (
			);
			dependencies = (
				{uitest_dep_id} /* PBXTargetDependency */,
			);
			name = DSHarnessGoUITests;
			productName = DSHarnessGoUITests;
			productReference = {uitest_product_ref} /* DSHarnessGoUITests.xctest */;
			productType = "com.apple.product-type.bundle.ui-testing";
		}};
/* End PBXNativeTarget section */

/* Begin PBXProject section */
		{proj_id} /* Project object */ = {{
			isa = PBXProject;
			attributes = {{
				BuildIndependentTargetsInParallel = 1;
				LastSwiftUpdateCheck = 2700;
				LastUpgradeCheck = 2700;
				TargetAttributes = {{
					{unittest_target_id} = {{
						TestTargetID = {target_id};
					}};
					{uitest_target_id} = {{
						TestTargetID = {target_id};
					}};
				}};
			}};
			buildConfigurationList = {proj_cfg_list} /* Build configuration list for PBXProject "DSHarnessGo" */;
			compatibilityVersion = "Xcode 15.0";
			developmentRegion = zh-Hans;
			hasScannedForEncodings = 0;
			knownRegions = (
				zh-Hans,
				en,
				Base,
			);
			mainGroup = {root_group};
			packageReferences = (
				{pkg_ref} /* XCLocalSwiftPackageReference "." */,
			);
			productRefGroup = {products_group} /* Products */;
			projectDirPath = "";
			projectRoot = "";
			targets = (
				{target_id} /* DSHarnessGo */,
				{unittest_target_id} /* DSHarnessGoTests */,
				{uitest_target_id} /* DSHarnessGoUITests */,
			);
		}};
/* End PBXProject section */

/* Begin PBXResourcesBuildPhase section */
		{resources_phase} /* Resources */ = {{
			isa = PBXResourcesBuildPhase;
			buildActionMask = 2147483647;
			files = (
{chr(10).join(resources_phase_ids)}
			);
			runOnlyForDeploymentPostprocessing = 0;
		}};
/* End PBXResourcesBuildPhase section */

/* Begin PBXSourcesBuildPhase section */
		{sources_phase} /* Sources */ = {{
			isa = PBXSourcesBuildPhase;
			buildActionMask = 2147483647;
			files = (
{chr(10).join(sources_phase_ids)}
			);
			runOnlyForDeploymentPostprocessing = 0;
		}};
		{unittest_sources_phase} /* Sources */ = {{
			isa = PBXSourcesBuildPhase;
			buildActionMask = 2147483647;
			files = (
{chr(10).join(unittest_sources_ids)}
			);
			runOnlyForDeploymentPostprocessing = 0;
		}};
		{uitest_sources_phase} /* Sources */ = {{
			isa = PBXSourcesBuildPhase;
			buildActionMask = 2147483647;
			files = (
{chr(10).join(uitest_sources_ids)}
			);
			runOnlyForDeploymentPostprocessing = 0;
		}};
/* End PBXSourcesBuildPhase section */

/* Begin PBXShellScriptBuildPhase section */
		{device_embed_script_phase} /* Embed Device-Only Frameworks */ = {{
			isa = PBXShellScriptBuildPhase;
			alwaysOutOfDate = 1;
			buildActionMask = 2147483647;
			files = (
			);
			inputPaths = (
			);
			name = "Embed Device-Only Frameworks";
			outputPaths = (
			);
			runOnlyForDeploymentPostprocessing = 0;
			shellPath = /bin/sh;
			shellScript = "{device_embed_shell}";
		}};
/* End PBXShellScriptBuildPhase section */

/* Begin PBXTargetDependency section */
		{unittest_dep_id} /* PBXTargetDependency */ = {{
			isa = PBXTargetDependency;
			target = {target_id} /* DSHarnessGo */;
			targetProxy = {unittest_proxy_id} /* PBXContainerItemProxy */;
		}};
		{uitest_dep_id} /* PBXTargetDependency */ = {{
			isa = PBXTargetDependency;
			target = {target_id} /* DSHarnessGo */;
			targetProxy = {uitest_proxy_id} /* PBXContainerItemProxy */;
		}};
/* End PBXTargetDependency section */

/* Begin XCBuildConfiguration section */
		{proj_debug} /* Debug */ = {{
			isa = XCBuildConfiguration;
			buildSettings = {{
				ALWAYS_SEARCH_USER_PATHS = NO;
				CLANG_ENABLE_MODULES = YES;
				ENABLE_STRICT_OBJC_MSGSEND = YES;
				GCC_OPTIMIZATION_LEVEL = 0;
				IPHONEOS_DEPLOYMENT_TARGET = 18.0;
				MTL_ENABLE_DEBUG_INFO = INCLUDE_SOURCE;
				ONLY_ACTIVE_ARCH = YES;
				SDKROOT = iphoneos;
				SWIFT_ACTIVE_COMPILATION_CONDITIONS = "DEBUG $(inherited)";
				SWIFT_OPTIMIZATION_LEVEL = "-Onone";
				SWIFT_VERSION = 6.0;
			}};
			name = Debug;
		}};
{proj_configuration(proj_release, "Release")}
{proj_configuration(proj_appstore, "AppStore")}

		{tgt_debug} /* Debug */ = {{
			isa = XCBuildConfiguration;
			buildSettings = {{
				ASSETCATALOG_COMPILER_APPICON_NAME = AppIcon;
				ASSETCATALOG_COMPILER_INCLUDE_ALL_APPICON_ASSETS = YES;
				CODE_SIGN_STYLE = Automatic;
				CURRENT_PROJECT_VERSION = 10303;
				DEVELOPMENT_TEAM = X942FW8YX4;
				ENABLE_TESTABILITY = YES;
				FRAMEWORK_SEARCH_PATHS = (
					"$(inherited)",
					"$(PROJECT_DIR)/Frameworks",
				);
{device_sdk_settings_block}				GENERATE_INFOPLIST_FILE = NO;
				CODE_SIGN_ENTITLEMENTS = App/DSHarnessGo.entitlements;
				INFOPLIST_FILE = App/Info.plist;
				IPHONEOS_DEPLOYMENT_TARGET = 18.0;
				LD_RUNPATH_SEARCH_PATHS = (
					"$(inherited)",
					"@executable_path/Frameworks",
				);
				MARKETING_VERSION = 1.3.2;
				OTHER_LDFLAGS = (
					"$(inherited)",
					"-lc++",
					"-framework",
					Accelerate,
					"-framework",
					Metal,
					"-framework",
					MetalKit,
					"-framework",
					CoreAudio,
					"-framework",
					AudioToolbox,
				);
				PRODUCT_BUNDLE_IDENTIFIER = top.dsharnessgo.ios;
				PRODUCT_NAME = DSHarnessGo;
				SUPPORTED_PLATFORMS = "iphoneos iphonesimulator";
				SUPPORTS_MACCATALYST = NO;
				SWIFT_EMIT_LOC_STRINGS = YES;
				SWIFT_VERSION = 6.0;
				TARGETED_DEVICE_FAMILY = "1,2";
			}};
			name = Debug;
		}};
{tgt_configuration(tgt_release, "Release")}
{tgt_configuration(tgt_appstore, "AppStore")}

		{unittest_debug} /* Debug */ = {{
			isa = XCBuildConfiguration;
			buildSettings = {{
				BUNDLE_LOADER = "$(TEST_HOST)";
				CODE_SIGN_STYLE = Automatic;
				CURRENT_PROJECT_VERSION = 1;
				DEVELOPMENT_TEAM = X942FW8YX4;
				FRAMEWORK_SEARCH_PATHS = (
					"$(inherited)",
					"$(PROJECT_DIR)/Frameworks",
				);
{device_sdk_settings_block}				GENERATE_INFOPLIST_FILE = YES;
				IPHONEOS_DEPLOYMENT_TARGET = 18.0;
				MARKETING_VERSION = 1.3.2;
				PRODUCT_BUNDLE_IDENTIFIER = top.dsharnessgo.ios.tests;
				PRODUCT_NAME = "$(TARGET_NAME)";
				SUPPORTED_PLATFORMS = "iphoneos iphonesimulator";
				SWIFT_VERSION = 6.0;
				TARGETED_DEVICE_FAMILY = "1,2";
				TEST_HOST = "$(BUILT_PRODUCTS_DIR)/DSHarnessGo.app/$(BUNDLE_EXECUTABLE_FOLDER_PATH)/DSHarnessGo";
			}};
			name = Debug;
		}};
{unittest_configuration(unittest_release, "Release")}
{unittest_configuration(unittest_appstore, "AppStore")}

		{uitest_debug} /* Debug */ = {{
			isa = XCBuildConfiguration;
			buildSettings = {{
				CODE_SIGN_STYLE = Automatic;
				CURRENT_PROJECT_VERSION = 1;
				DEVELOPMENT_TEAM = X942FW8YX4;
				GENERATE_INFOPLIST_FILE = YES;
				IPHONEOS_DEPLOYMENT_TARGET = 18.0;
				MARKETING_VERSION = 1.3.2;
				PRODUCT_BUNDLE_IDENTIFIER = top.dsharnessgo.ios.uitests;
				PRODUCT_NAME = "$(TARGET_NAME)";
				SUPPORTED_PLATFORMS = "iphoneos iphonesimulator";
				SWIFT_VERSION = 6.0;
				TARGETED_DEVICE_FAMILY = "1,2";
				TEST_TARGET_NAME = DSHarnessGo;
			}};
			name = Debug;
		}};
{uitest_configuration(uitest_release, "Release")}
{uitest_configuration(uitest_appstore, "AppStore")}

/* End XCBuildConfiguration section */

/* Begin XCConfigurationList section */
		{proj_cfg_list} /* Build configuration list for PBXProject "DSHarnessGo" */ = {{
			isa = XCConfigurationList;
			buildConfigurations = (
				{proj_debug} /* Debug */,
				{proj_release} /* Release */,
				{proj_appstore} /* AppStore */,
			);
			defaultConfigurationIsVisible = 0;
			defaultConfigurationName = Debug;
		}};
		{target_cfg_list} /* Build configuration list for PBXNativeTarget "DSHarnessGo" */ = {{
			isa = XCConfigurationList;
			buildConfigurations = (
				{tgt_debug} /* Debug */,
				{tgt_release} /* Release */,
				{tgt_appstore} /* AppStore */,
			);
			defaultConfigurationIsVisible = 0;
			defaultConfigurationName = Debug;
		}};
		{unittest_cfg_list} /* Build configuration list for PBXNativeTarget "DSHarnessGoTests" */ = {{
			isa = XCConfigurationList;
			buildConfigurations = (
				{unittest_debug} /* Debug */,
				{unittest_release} /* Release */,
				{unittest_appstore} /* AppStore */,
			);
			defaultConfigurationIsVisible = 0;
			defaultConfigurationName = Debug;
		}};
		{uitest_cfg_list} /* Build configuration list for PBXNativeTarget "DSHarnessGoUITests" */ = {{
			isa = XCConfigurationList;
			buildConfigurations = (
				{uitest_debug} /* Debug */,
				{uitest_release} /* Release */,
				{uitest_appstore} /* AppStore */,
			);
			defaultConfigurationIsVisible = 0;
			defaultConfigurationName = Debug;
		}};
/* End XCConfigurationList section */

/* Begin XCLocalSwiftPackageReference section */
		{pkg_ref} /* XCLocalSwiftPackageReference "." */ = {{
			isa = XCLocalSwiftPackageReference;
			relativePath = ".";
		}};
/* End XCLocalSwiftPackageReference section */

/* Begin XCSwiftPackageProductDependency section */
		{pkg_prod} /* DSHarnessCore */ = {{
			isa = XCSwiftPackageProductDependency;
			package = {pkg_ref} /* XCLocalSwiftPackageReference "." */;
			productName = DSHarnessCore;
		}};
		{unittest_pkg_prod} /* DSHarnessCore */ = {{
			isa = XCSwiftPackageProductDependency;
			package = {pkg_ref} /* XCLocalSwiftPackageReference "." */;
			productName = DSHarnessCore;
		}};
/* End XCSwiftPackageProductDependency section */
	}};
	rootObject = {proj_id} /* Project object */;
}}
"""
(PROJ / "project.pbxproj").write_text(pbxproj, encoding="utf-8")

scheme = f"""<?xml version="1.0" encoding="UTF-8"?>
<Scheme
   LastUpgradeVersion = "2700"
   version = "1.7">
   <BuildAction
      parallelizeBuildables = "YES"
      buildImplicitDependencies = "YES">
      <BuildActionEntries>
         <BuildActionEntry
            buildForTesting = "YES"
            buildForRunning = "YES"
            buildForProfiling = "YES"
            buildForArchiving = "YES"
            buildForAnalyzing = "YES">
            <BuildableReference
               BuildableIdentifier = "primary"
               BlueprintIdentifier = "{target_id}"
               BuildableName = "DSHarnessGo.app"
               BlueprintName = "DSHarnessGo"
               ReferencedContainer = "container:DSHarnessGo.xcodeproj">
            </BuildableReference>
         </BuildActionEntry>
      </BuildActionEntries>
   </BuildAction>
   <TestAction
      buildConfiguration = "Debug"
      selectedDebuggerIdentifier = "Xcode.DebuggerFoundation.Debugger.LLDB"
      selectedLauncherIdentifier = "Xcode.DebuggerFoundation.Launcher.LLDB"
      shouldUseLaunchSchemeArgsEnv = "YES">
      <Testables>
         <TestableReference
            skipped = "NO">
            <BuildableReference
               BuildableIdentifier = "primary"
               BlueprintIdentifier = "{unittest_target_id}"
               BuildableName = "DSHarnessGoTests.xctest"
               BlueprintName = "DSHarnessGoTests"
               ReferencedContainer = "container:DSHarnessGo.xcodeproj">
            </BuildableReference>
         </TestableReference>
         <TestableReference
            skipped = "NO">
            <BuildableReference
               BuildableIdentifier = "primary"
               BlueprintIdentifier = "{uitest_target_id}"
               BuildableName = "DSHarnessGoUITests.xctest"
               BlueprintName = "DSHarnessGoUITests"
               ReferencedContainer = "container:DSHarnessGo.xcodeproj">
            </BuildableReference>
         </TestableReference>
      </Testables>
   </TestAction>
   <LaunchAction
      buildConfiguration = "Debug"
      selectedDebuggerIdentifier = "Xcode.DebuggerFoundation.Debugger.LLDB"
      selectedLauncherIdentifier = "Xcode.DebuggerFoundation.Launcher.LLDB"
      launchStyle = "0"
      useCustomWorkingDirectory = "NO"
      ignoresPersistentStateOnLaunch = "NO"
      debugDocumentVersioning = "YES"
      debugServiceExtension = "internal"
      allowLocationSimulation = "YES">
      <BuildableProductRunnable
         runnableDebuggingMode = "0">
         <BuildableReference
            BuildableIdentifier = "primary"
            BlueprintIdentifier = "{target_id}"
            BuildableName = "DSHarnessGo.app"
            BlueprintName = "DSHarnessGo"
            ReferencedContainer = "container:DSHarnessGo.xcodeproj">
         </BuildableReference>
      </BuildableProductRunnable>
   </LaunchAction>
</Scheme>
"""
(PROJ / "xcshareddata" / "xcschemes" / "DSHarnessGo.xcscheme").write_text(scheme, encoding="utf-8")
print(f"Regenerated {PROJ} with {len(swift_files)} app files + {len(unit_test_files)} unit test files + {len(ui_test_files)} UI test files.")
