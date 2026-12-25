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
ui_test_files = sorted(p.relative_to(IOS).as_posix() for p in (IOS / "UITests").rglob("*.swift"))

file_refs = []
build_files = []
sources_phase_ids = []
resources_phase_ids = []
group_children = []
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

for res_rel, res_label in [("App/Resources/Pets", "Pets"), ("App/Resources/Marketplace", "Marketplace")]:
    fref = uid(f"fref:{res_rel}")
    bfile = uid(f"bfile:{res_rel}")
    file_refs.append(f'\t\t{fref} /* {res_label} */ = {{isa = PBXFileReference; lastKnownFileType = folder; path = "{res_rel}"; sourceTree = "<group>"; }};')
    build_files.append(f'\t\t{bfile} /* {res_label} in Resources */ = {{isa = PBXBuildFile; fileRef = {fref} /* {res_label} */; }};')
    resources_phase_ids.append(f'\t\t\t\t{bfile} /* {res_label} in Resources */,')
    group_children.append(f'\t\t\t\t{fref} /* {res_label} */,')

info_fref = uid("fref:App/Info.plist")
file_refs.append(f'\t\t{info_fref} /* Info.plist */ = {{isa = PBXFileReference; lastKnownFileType = text.plist.xml; path = "App/Info.plist"; sourceTree = "<group>"; }};')
group_children.append(f'\t\t\t\t{info_fref} /* Info.plist */,')

product_ref = uid("product:DSHarnessGo.app")
uitest_product_ref = uid("product:DSHarnessGoUITests.xctest")
file_refs.append(f'\t\t{product_ref} /* DSHarnessGo.app */ = {{isa = PBXFileReference; explicitFileType = wrapper.application; includeInIndex = 0; path = DSHarnessGo.app; sourceTree = BUILT_PRODUCTS_DIR; }};')
file_refs.append(f'\t\t{uitest_product_ref} /* DSHarnessGoUITests.xctest */ = {{isa = PBXFileReference; explicitFileType = wrapper.cfbundle; includeInIndex = 0; path = DSHarnessGoUITests.xctest; sourceTree = BUILT_PRODUCTS_DIR; }};')

pkg_ref = uid("pkg:local-core")
pkg_prod = uid("pkgprod:DSHarnessCore")
pkg_bfile = uid("bfile:DSHarnessCore")
build_files.append(f'\t\t{pkg_bfile} /* DSHarnessCore in Frameworks */ = {{isa = PBXBuildFile; productRef = {pkg_prod} /* DSHarnessCore */; }};')

root_group = uid("group:root")
app_group = uid("group:App")
uitest_group = uid("group:UITests")
products_group = uid("group:Products")
target_id = uid("target:DSHarnessGo")
uitest_target_id = uid("target:DSHarnessGoUITests")
uitest_dep_id = uid("dep:uitest-app")
uitest_proxy_id = uid("proxy:uitest-app")
sources_phase = uid("phase:sources")
frameworks_phase = uid("phase:frameworks")
resources_phase = uid("phase:resources")
uitest_sources_phase = uid("phase:uitest-sources")
uitest_frameworks_phase = uid("phase:uitest-frameworks")
proj_id = uid("project:DSHarnessGo")
proj_cfg_list = uid("cfglist:project")
target_cfg_list = uid("cfglist:target")
uitest_cfg_list = uid("cfglist:uitest")
proj_debug = uid("cfg:proj:debug")
proj_release = uid("cfg:proj:release")
tgt_debug = uid("cfg:tgt:debug")
tgt_release = uid("cfg:tgt:release")
uitest_debug = uid("cfg:uitest:debug")
uitest_release = uid("cfg:uitest:release")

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
		{uitest_proxy_id} /* PBXContainerItemProxy */ = {{
			isa = PBXContainerItemProxy;
			containerPortal = {proj_id} /* Project object */;
			proxyType = 1;
			remoteGlobalIDString = {target_id};
			remoteInfo = DSHarnessGo;
		}};
/* End PBXContainerItemProxy section */

/* Begin PBXFileReference section */
{chr(10).join(file_refs)}
/* End PBXFileReference section */

/* Begin PBXFrameworksBuildPhase section */
		{frameworks_phase} /* Frameworks */ = {{
			isa = PBXFrameworksBuildPhase;
			buildActionMask = 2147483647;
			files = (
				{pkg_bfile} /* DSHarnessCore in Frameworks */,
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
				{uitest_group} /* UITests */,
				{products_group} /* Products */,
			);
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
		{uitest_sources_phase} /* Sources */ = {{
			isa = PBXSourcesBuildPhase;
			buildActionMask = 2147483647;
			files = (
{chr(10).join(uitest_sources_ids)}
			);
			runOnlyForDeploymentPostprocessing = 0;
		}};
/* End PBXSourcesBuildPhase section */

/* Begin PBXTargetDependency section */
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
		{proj_release} /* Release */ = {{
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
			name = Release;
		}};
		{tgt_debug} /* Debug */ = {{
			isa = XCBuildConfiguration;
			buildSettings = {{
				ASSETCATALOG_COMPILER_APPICON_NAME = AppIcon;
				ASSETCATALOG_COMPILER_INCLUDE_ALL_APPICON_ASSETS = YES;
				CODE_SIGN_STYLE = Automatic;
				CURRENT_PROJECT_VERSION = 10100;
				GENERATE_INFOPLIST_FILE = NO;
				INFOPLIST_FILE = App/Info.plist;
				IPHONEOS_DEPLOYMENT_TARGET = 18.0;
				LD_RUNPATH_SEARCH_PATHS = (
					"$(inherited)",
					"@executable_path/Frameworks",
				);
				MARKETING_VERSION = 1.1.0;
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
		{tgt_release} /* Release */ = {{
			isa = XCBuildConfiguration;
			buildSettings = {{
				ASSETCATALOG_COMPILER_APPICON_NAME = AppIcon;
				ASSETCATALOG_COMPILER_INCLUDE_ALL_APPICON_ASSETS = YES;
				CODE_SIGN_STYLE = Automatic;
				CURRENT_PROJECT_VERSION = 10100;
				GENERATE_INFOPLIST_FILE = NO;
				INFOPLIST_FILE = App/Info.plist;
				IPHONEOS_DEPLOYMENT_TARGET = 18.0;
				LD_RUNPATH_SEARCH_PATHS = (
					"$(inherited)",
					"@executable_path/Frameworks",
				);
				MARKETING_VERSION = 1.1.0;
				PRODUCT_BUNDLE_IDENTIFIER = top.dsharnessgo.ios;
				PRODUCT_NAME = DSHarnessGo;
				SUPPORTED_PLATFORMS = "iphoneos iphonesimulator";
				SUPPORTS_MACCATALYST = NO;
				SWIFT_EMIT_LOC_STRINGS = YES;
				SWIFT_VERSION = 6.0;
				TARGETED_DEVICE_FAMILY = "1,2";
			}};
			name = Release;
		}};
		{uitest_debug} /* Debug */ = {{
			isa = XCBuildConfiguration;
			buildSettings = {{
				CODE_SIGN_STYLE = Automatic;
				CURRENT_PROJECT_VERSION = 1;
				GENERATE_INFOPLIST_FILE = YES;
				IPHONEOS_DEPLOYMENT_TARGET = 18.0;
				MARKETING_VERSION = 1.0;
				PRODUCT_BUNDLE_IDENTIFIER = top.dsharnessgo.ios.uitests;
				PRODUCT_NAME = "$(TARGET_NAME)";
				SUPPORTED_PLATFORMS = "iphoneos iphonesimulator";
				SWIFT_VERSION = 6.0;
				TARGETED_DEVICE_FAMILY = "1,2";
				TEST_TARGET_NAME = DSHarnessGo;
			}};
			name = Debug;
		}};
		{uitest_release} /* Release */ = {{
			isa = XCBuildConfiguration;
			buildSettings = {{
				CODE_SIGN_STYLE = Automatic;
				CURRENT_PROJECT_VERSION = 1;
				GENERATE_INFOPLIST_FILE = YES;
				IPHONEOS_DEPLOYMENT_TARGET = 18.0;
				MARKETING_VERSION = 1.0;
				PRODUCT_BUNDLE_IDENTIFIER = top.dsharnessgo.ios.uitests;
				PRODUCT_NAME = "$(TARGET_NAME)";
				SUPPORTED_PLATFORMS = "iphoneos iphonesimulator";
				SWIFT_VERSION = 6.0;
				TARGETED_DEVICE_FAMILY = "1,2";
				TEST_TARGET_NAME = DSHarnessGo;
			}};
			name = Release;
		}};
/* End XCBuildConfiguration section */

/* Begin XCConfigurationList section */
		{proj_cfg_list} /* Build configuration list for PBXProject "DSHarnessGo" */ = {{
			isa = XCConfigurationList;
			buildConfigurations = (
				{proj_debug} /* Debug */,
				{proj_release} /* Release */,
			);
			defaultConfigurationIsVisible = 0;
			defaultConfigurationName = Debug;
		}};
		{target_cfg_list} /* Build configuration list for PBXNativeTarget "DSHarnessGo" */ = {{
			isa = XCConfigurationList;
			buildConfigurations = (
				{tgt_debug} /* Debug */,
				{tgt_release} /* Release */,
			);
			defaultConfigurationIsVisible = 0;
			defaultConfigurationName = Debug;
		}};
		{uitest_cfg_list} /* Build configuration list for PBXNativeTarget "DSHarnessGoUITests" */ = {{
			isa = XCConfigurationList;
			buildConfigurations = (
				{uitest_debug} /* Debug */,
				{uitest_release} /* Release */,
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
print(f"Regenerated {PROJ} with {len(swift_files)} app files + {len(ui_test_files)} UI test files.")
