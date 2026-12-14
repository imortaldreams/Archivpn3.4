# Archivpn

Android (Kotlin + Compose, MVVM) : tunnel VPN réel (`VpnService` + hev-socks5-tunnel) avec SSH+Payload, HTTP Payload,
SNI/TLS, DNS tunnel (dnstt) et V2Ray/Xray ; configs `.archivpn` chiffrées (AES-256-GCM) liées à l'ID d'installation ;
admin Supabase ; partage de connexion ; dashboard débit/consommation.

## Lancer le build
1. Créez un dépôt GitHub, poussez ce dossier (branche `main`).
2. **Icône Mario** : ajoutez votre image carrée `icon-source/mario_icon.png` (≥ 512 px) AVANT le push.
   Sans elle, une icône de secours est utilisée. (Personnage Nintendo : OK en sideload, refusé sur Google Play.)
3. Settings > Secrets and variables > Actions, ajoutez (tous optionnels sauf recommandation) :
   `ARCHIVPN_SECRET` (secret de dérivation des .archivpn — **changez-le**), `SUPABASE_URL`, `SUPABASE_ANON_KEY`,
   et pour la release : `KEYSTORE_BASE64`, `STORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.
4. Onglet Actions > « Build Archivpn APK » > Run workflow. Téléchargez l'artefact `app-debug.apk`.
   (Release : cochez `release`.)

## Configurer les serveurs
- **SSH + Payload** : hôte/port SSH, utilisateur, mot de passe, payload ex. `GET / HTTP/1.1[crlf]Host: exemple.com[crlf]Upgrade: websocket[crlf][crlf]`.
  Si un proxy HTTP distant est requis, renseignez Proxy hôte/port (le payload part vers le proxy, `[host_port]` = hôte SSH).
- **HTTP Payload** : comme ci-dessus, avec proxy distant + payload.
- **SNI/TLS** : hôte/port du serveur SSH-sur-TLS (ex. stunnel/nginx), champ SNI = domaine à présenter.
- **DNS Tunnel** : serveur dnstt (domaine NS, clé publique) + compte SSH du serveur ; résolveur `IP:53`, `host:853` (DoT) ou `https://…` (DoH).
- **V2Ray/Xray** : collez un outbound JSON (VMess/VLESS/Trojan) ou une config complète ; inbounds/routing/dns sont remplacés par l'app.

## Supabase (admin distant)
Exécutez `supabase.sql`, créez l'utilisateur admin (Auth), mettez son email dans les policies. Dans l'app : Compte > Accès administrateur
(PIN local) > Connexion (email/mot de passe Supabase) > Publier / activer / désactiver / supprimer des serveurs, maintenance, annonces.
Les serveurs sont stockés chiffrés ; `target_instance` permet de les réserver à un AppInstanceID.

## Limites connues (honnêteté)
- Code **non compilé ni testé sur appareil** dans cet environnement : attendez-vous à corriger quelques erreurs au premier build.
- Le nom de classe JNI `hev.htproxy.TProxyService` doit correspondre à la version de hev-socks5-tunnel compilée ; sinon ajustez `APP_CFLAGS`
  (`-DPKGNAME=… -DCLSNAME=…`) dans le workflow.
- Seul `arm64-v8a` est packagé. UDP non tunnelé (le DNS passe par mapdns côté serveur).
- Le secret `.archivpn` est embarqué dans l'APK : le verrouillage/masquage est dissuasif, pas inviolable face à un appareil rooté/décompilation.
- Pas de parsing d'URI `vless://` / `vmess://` / `trojan://` (JSON uniquement). Cache hors-ligne en SharedPreferences chiffrées (pas Room).
- SSH : `StrictHostKeyChecking=no` ; SNI/TLS : certificat non vérifié (nécessaire pour le fronting).
