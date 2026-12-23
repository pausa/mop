let
  nixpkgs = fetchTarball "https://github.com/NixOS/nixpkgs/tarball/nixos-26.05";
  pkgs = import nixpkgs {
    config = {
      allowUnfree = true;
      android_sdk.accept_license = true;
    };
    overlays = [];
  };
  androidComposition = pkgs.androidenv.composeAndroidPackages {
    includeNDK = false;
    includeSystemImages = false;
    includeEmulator = false;
    platformVersions = ["34"];
    buildToolsVersions = ["34.0.0"];
  };
in
pkgs.mkShellNoCC {
  packages = with pkgs; [
    gradle
    jdk17
    kotlin
    glibc
    androidComposition.androidsdk
    androidComposition.platform-tools
    # Using 2 language servers for experimentation purposes
    kotlin-language-server
    # Removed: pinned kotlinlsp version 404s upstream (JetBrains CDN);
    # dev-only dependency, not required for compilation.
    # (callPackage ./nix/kotlinlsp.nix {})
    signal-cli
  ];

  LANG = "C.UTF-8";
  LC_ALL = "C.UTF-8";
  JAVA_HOME = pkgs.jdk17.home;

  ANDROID_HOME = "${androidComposition.androidsdk}/libexec/android-sdk";
}
