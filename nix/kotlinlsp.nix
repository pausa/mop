{
  stdenv,
  fetchzip,
}:

let
  v = "262.9593.0";
in
stdenv.mkDerivation {
  pname = "kotlinlsp";
  version= "v${v}";

  src = fetchzip {
    url = "https://download-cdn.jetbrains.com/language-server/kotlin-server/${v}/kotlin-server-${v}.tar.gz";
    sha256 = "sha256-6ajvuyFga+IL9eLqNKCPphdVwRxpFQSQOy54HGreEqw=";
  };

  installPhase = ''
    mkdir -p $out/bin
    cp -r * $out/
  '';  
    
}
