Output project/docs/assets/demo.gif

Require docker
Require terraform
Require mvn
Require make

Set Shell "bash"
Set FontSize 14
Set Width 1280
Set Height 900
Set TypingSpeed 30ms
Set Padding 20

Type "# Zero-Trust Document Vault: Verify no static DB password exists"
Enter
Sleep 500ms
Type "grep -n 'spring.datasource.password' project/backend/src/main/resources/application.yml || echo '0 matches: no static DB password'"
Enter
Sleep 1s

Type "head -n 14 project/backend/src/main/resources/application.yml"
Enter
Sleep 1500ms

Type "terraform -chdir=project/infra fmt -check -recursive && terraform -chdir=project/infra validate"
Enter
Sleep 2s

Type "clear"
Enter
Sleep 400ms

Type "COMPOSE_PROGRESS=plain make -C project verify-e2e"
Enter
Wait+Screen@90s /End-to-end Zero-Trust verification PASSED./
Sleep 3s
