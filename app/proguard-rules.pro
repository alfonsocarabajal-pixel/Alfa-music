# Contrato con el motor: el motor (cargado aparte) usa estas clases tal cual.
-keep class uy.eco.musica.api.** { *; }
-keep interface uy.eco.musica.api.** { *; }

# Clases opcionales que referencian librerías que no existen en Android.
-dontwarn **
