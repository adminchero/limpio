package app.limpio;

interface IShellService {
    // Código reservado por Shizuku para cerrar el servicio.
    void destroy() = 16777114;
    int trimCaches() = 1;
    int uninstall(String pkg, int user) = 2;
    // Carpetas de Android/data y Android/obb que no están en "installed": una por línea, "ruta<TAB>bytes".
    String leftovers(String root, in List<String> installed) = 3;
    boolean deleteLeftover(String path) = 4;
    String thermal() = 5;
    // Archivos de Android/data de una app, en el formato de AppFiles.encode().
    String appFiles(String root, String pkg) = 6;
    boolean deleteAppFile(String path) = 7;
    // Instala la versión nueva de Limpio y, con "reopen", la abre. Devuelve lo que respondió Android.
    String update(String path, int user, boolean reopen) = 8;
}
