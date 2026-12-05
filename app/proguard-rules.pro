# Minify ist deaktiviert. Falls aktiviert, JavaMail-Klassen behalten:
-keep class com.sun.mail.** { *; }
-keep class javax.mail.** { *; }
-keep class javax.activation.** { *; }
-dontwarn java.awt.**
-dontwarn javax.security.sasl.**
