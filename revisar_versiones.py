#!/usr/bin/env python3
"""Revisor de versiones de Android para la APK Monedas (sin teléfono y sin emulador).

Marca todo uso de una clase, método o campo del framework (o de java.*) que NO existe en
Android 10 (API 29, el minSdk) y que no está protegido por `if (Build.VERSION.SDK_INT >= N)`.

Fuente de datos: ~/Android/sdk/platforms/android-36/data/api-versions.xml (viene con la
plataforma 36; dice desde qué API existe cada clase, método y campo; es la misma tabla que usa
Android Lint para su regla «NewApi»).

Cómo lee el código: compila src/ con javac (igual que construir.sh) en una carpeta temporal y
lee el bytecode con `javap -v`: así sale cada referencia exacta (clase, método con su firma,
campo) con su número de línea. Luego mira en el .java si esa línea está dentro de un bloque
protegido (if SDK_INT >= N {…}, else de if SDK_INT < N, «if (SDK_INT < N) return;» antes, o
«SDK_INT >= N ? … : …»), o si el método solo se llama desde bloques protegidos.
Las constantes (static final) que javac copia dentro del código no quedan en el bytecode: esas se
buscan en el .java por nombre.

Uso:  python3 revisar_versiones.py            (revisa src/ y AndroidManifest.xml de esta carpeta)
      python3 revisar_versiones.py --src DIR [--manifest ARCHIVO]
Sale con código 1 si hay usos sin proteger.
"""
import argparse
import os
import re
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET

AQUI = os.path.dirname(os.path.abspath(__file__))
SDK = os.path.expanduser("~/Android/sdk")
PLATAFORMA = os.path.join(SDK, "platforms/android-36")
API_XML = os.path.join(PLATAFORMA, "data/api-versions.xml")
ANDROID_JAR = os.path.join(PLATAFORMA, "android.jar")
JDK = os.path.expanduser("~/Android/jdk/bin")
MIN_SDK = 29

NOMBRE_ANDROID = {21: "5", 22: "5.1", 23: "6", 24: "7", 25: "7.1", 26: "8", 27: "8.1", 28: "9", 29: "10",
                  30: "11", 31: "12", 32: "12L", 33: "13", 34: "14", 35: "15", 36: "16"}
VERSION_CODES = {"BASE": 1, "CUPCAKE": 3, "DONUT": 4, "ECLAIR": 5, "FROYO": 8, "GINGERBREAD": 9,
                 "HONEYCOMB": 11, "ICE_CREAM_SANDWICH": 14, "JELLY_BEAN": 16, "JELLY_BEAN_MR1": 17,
                 "JELLY_BEAN_MR2": 18, "KITKAT": 19, "LOLLIPOP": 21, "LOLLIPOP_MR1": 22, "M": 23, "N": 24,
                 "N_MR1": 25, "O": 26, "O_MR1": 27, "P": 28, "Q": 29, "R": 30, "S": 31, "S_V2": 32,
                 "TIRAMISU": 33, "UPSIDE_DOWN_CAKE": 34, "VANILLA_ICE_CREAM": 35, "BAKLAVA": 36}
INF = 10 ** 6


def android(api):
    return "Android %s (API %d)" % (NOMBRE_ANDROID.get(api, "?"), api)


def num_since(s):
    """since="33" o, en algunas, "33:4,1000000:12" (extensiones): vale el primer número."""
    if not s:
        return None
    m = re.match(r"\d+", s)
    return int(m.group()) if m else None


# ───────────────────────── tabla de versiones del SDK ─────────────────────────
class Api:
    def __init__(self, ruta):
        self.clases = {}  # nombre interno -> dict(since, miembros{clave: since}, padres[])
        for _, el in ET.iterparse(ruta, events=("end",)):
            if el.tag != "class":
                continue
            since = num_since(el.get("since")) or 1
            miembros, padres = {}, []
            for h in el:
                if h.tag in ("extends", "implements"):
                    padres.append(h.get("name"))
                elif h.tag in ("method", "field"):
                    miembros[h.get("name")] = num_since(h.get("since")) or since
            self.clases[el.get("name")] = {"since": since, "miembros": miembros, "padres": padres}
            el.clear()

    def clase(self, nombre):
        c = self.clases.get(nombre)
        return c["since"] if c else None

    def miembro(self, clase, clave, visto=None):
        """Busca el miembro en la clase y en sus padres; devuelve su API o None si no está."""
        visto = visto or set()
        if clase in visto or clase not in self.clases:
            return None
        visto.add(clase)
        c = self.clases[clase]
        if clave in c["miembros"]:
            return c["miembros"][clave]
        for p in c["padres"]:
            r = self.miembro(p, clave, visto)
            if r is not None:
                return r
        return None

    def campo_por_nombre(self, clase, nombre):
        return self.miembro(clase, nombre)


# ───────────────────────── bytecode (javap -v) ─────────────────────────
RE_REF = re.compile(r"//\s*(Method|InterfaceMethod|Field|class)\s+(.+)$")
RE_INDY = re.compile(r"//\s*InvokeDynamic\s+#(\d+):\S+?:\(.*\)L([^;]+);")


class Metodo:
    def __init__(self, clase, nombre, desc):
        self.clase, self.nombre, self.desc = clase, nombre, desc
        self.refs = []       # (linea, tipo, dueño, clave)
        self.llamadas = []   # (linea, clase, nombre, desc) a métodos de la app
        self.indys = []      # (linea, numero_bootstrap, interfaz)
        self.lineas = []     # (offset, linea)

    def clave(self):
        return (self.clase, self.nombre, self.desc)


class ClaseApp:
    def __init__(self):
        self.nombre = self.fuente = self.super = None
        self.interfaces = []
        self.metodos = []
        self.bootstrap = {}   # n -> (clase, nombre, desc) del método al que apunta la lambda / referencia
        self.linea_decl = None


def leer_javap(texto):
    c = ClaseApp()
    m = re.search(r'Compiled from "([^"]+)"', texto)
    c.fuente = m.group(1) if m else None
    m = re.search(r"this_class: #\d+\s+// (\S+)", texto)
    c.nombre = m.group(1)
    m = re.search(r"super_class: #\d+\s+// (\S+)", texto)
    c.super = m.group(1) if m else None
    m = re.search(r"^\S.*?\b(?:class|interface) \S+(?: extends ([^{]+?))?(?: implements ([^{]+?))?\s*$", texto, re.M)
    if m and m.group(2):
        c.interfaces = [x.strip().split("<")[0].replace(".", "/") for x in m.group(2).split(",")]
    if " interface " in (m.group(0) if m else "") and m.group(1):
        c.interfaces += [x.strip().split("<")[0].replace(".", "/") for x in m.group(1).split(",")]
    simple = c.nombre.split("/")[-1]
    actual = None
    estado = None
    pendiente = None   # (offset, ref) esperando LineNumberTable
    lineas = texto.split("\n")
    i = 0
    while i < len(lineas):
        ln = lineas[i]
        if ln.startswith("BootstrapMethods:"):
            n = None
            for l2 in lineas[i + 1:]:
                mm = re.match(r"\s+(\d+): #\d+ ", l2)
                if mm:
                    n = int(mm.group(1))
                    continue
                mm = re.match(r"\s+#\d+ REF_\w+ ([^.\s]+)\.([^:]+):(\S+)", l2)
                if mm and n is not None:
                    c.bootstrap[n] = (mm.group(1), mm.group(2).strip('"'), mm.group(3))
                if l2 and not l2.startswith(" "):
                    break
            break
        cab = re.match(r"^  (?:[\w$<>\[\]., ]+ )?([\w$<>]+)\((.*)\)(?: throws [^;]+)?;$", ln) or re.match(r"^  (static) \{\};$", ln)
        if cab and i + 1 < len(lineas) and "descriptor:" in lineas[i + 1]:
            nombre = cab.group(1)
            if ln.strip() == "static {};":
                nombre = "<clinit>"
            elif nombre == c.nombre.replace("/", "."):
                nombre = "<init>"
            elif nombre.split(".")[-1] == simple.split("$")[-1] or nombre == c.nombre.replace("/", ".").replace("$", "."):
                nombre = "<init>"
            desc = lineas[i + 1].split("descriptor:")[1].strip()
            actual = Metodo(c.nombre, nombre, desc)
            c.metodos.append(actual)
            estado = None
            i += 2
            continue
        if actual is not None:
            s = ln.strip()
            if s == "Code:":
                estado = "code"
            elif s == "LineNumberTable:":
                estado = "lineas"
            elif s.endswith(":") and not re.match(r"\d+:", s) and estado == "lineas":
                estado = None
            if estado == "code":
                mm = re.match(r"\s+(\d+): (\w+)", ln)
                if mm:
                    off, op = int(mm.group(1)), mm.group(2)
                    mi = RE_INDY.search(ln)
                    if op == "invokedynamic" and mi:
                        actual.indys.append([off, int(mi.group(1)), mi.group(2)])
                    mr = RE_REF.search(ln)
                    if mr and op != "invokedynamic":
                        tipo, ref = mr.groups()
                        actual.refs.append([off, tipo, ref, op])
            elif estado == "lineas":
                mm = re.match(r"\s+line (\d+): (\d+)", ln)
                if mm:
                    actual.lineas.append((int(mm.group(2)), int(mm.group(1))))
        i += 1
    # offset -> línea
    for met in c.metodos:
        tabla = sorted(met.lineas)

        def linea_de(off):
            l = tabla[0][1] if tabla else 0
            for o, n in tabla:
                if o <= off:
                    l = n
                else:
                    break
            return l
        met.refs = [(linea_de(o), t, r, op) for o, t, r, op in met.refs]
        met.indys = [(linea_de(o), n, itf) for o, n, itf in met.indys]
        met.primera_linea = min((n for _, n in tabla), default=0)
    return c


def separar_ref(tipo, ref, clase_actual):
    """'android/app/Activity.foo:(I)V' -> ('android/app/Activity', 'foo', '(I)V'); sin dueño = clase actual."""
    if tipo == "class":
        r = ref.strip('"')
        if r.startswith("["):
            m = re.search(r"L([^;]+);", r)
            return (m.group(1) if m else None), None, None
        return r, None, None
    nombre_desc = ref
    dueno = clase_actual
    m = re.match(r'^(.+?)\.("?[^".:]+"?):(.+)$', ref)
    if m and "/" in m.group(1) or (m and ":" not in m.group(1)):
        if m:
            dueno, nom, desc = m.group(1), m.group(2), m.group(3)
            return dueno, nom.strip('"'), desc
    m = re.match(r'^("?[^":]+"?):(.+)$', nombre_desc)
    return dueno, m.group(1).strip('"'), m.group(2)


# ───────────────────────── fuente .java: bloques protegidos ─────────────────────────
def limpiar(src):
    """Quita comentarios y textos entre comillas (deja espacios; las posiciones y líneas no cambian)."""
    out, i, n = list(src), 0, len(src)
    while i < n:
        if src.startswith("//", i):
            j = src.find("\n", i)
            j = n if j < 0 else j
            for k in range(i, j):
                out[k] = " "
            i = j
        elif src.startswith("/*", i):
            j = src.find("*/", i + 2)
            j = n if j < 0 else j + 2
            for k in range(i, j):
                if out[k] != "\n":
                    out[k] = " "
            i = j
        elif src.startswith('"""', i):
            j = src.find('"""', i + 3)
            j = n if j < 0 else j + 3
            for k in range(i + 1, j - 1):
                if out[k] != "\n":
                    out[k] = " "
            i = j
        elif src[i] in "\"'":
            q, j = src[i], i + 1
            while j < n and src[j] != q and src[j] != "\n":
                j += 2 if src[j] == "\\" else 1
            for k in range(i + 1, min(j, n)):
                out[k] = " "
            i = j + 1
        else:
            i += 1
    return "".join(out)


def valor_api(t):
    t = t.strip().strip("()").strip()
    if re.fullmatch(r"\d+", t):
        return int(t)
    return VERSION_CODES.get(t.split(".")[-1])


SDK_RE = r"(?:\w+\.)*SDK_INT"
VAL_RE = r"(\d+|(?:\w+\.)*[A-Z][A-Z0-9_]*)"
POSITIVOS = [(re.compile(SDK_RE + r"\s*>=\s*" + VAL_RE), 0), (re.compile(SDK_RE + r"\s*>\s*" + VAL_RE), 1),
             (re.compile(VAL_RE + r"\s*<=\s*" + SDK_RE), 0), (re.compile(VAL_RE + r"\s*<\s*" + SDK_RE), 1)]
NEGATIVOS = [(re.compile(SDK_RE + r"\s*<\s*" + VAL_RE), 0), (re.compile(SDK_RE + r"\s*<=\s*" + VAL_RE), 1),
             (re.compile(VAL_RE + r"\s*>\s*" + SDK_RE), 0), (re.compile(VAL_RE + r"\s*>=\s*" + SDK_RE), 1)]


def nivel_cond(cond, patrones):
    mejor = None
    for rx, extra in patrones:
        for m in rx.finditer(cond):
            v = valor_api(m.group(1))
            if v is not None:
                v += extra
                mejor = v if mejor is None else max(mejor, v)
    return mejor


def parentesis(s, i):
    """s[i] == '(' -> índice del ')' que lo cierra."""
    d = 0
    for j in range(i, len(s)):
        if s[j] == "(":
            d += 1
        elif s[j] == ")":
            d -= 1
            if d == 0:
                return j
    return len(s) - 1


def fin_sentencia(s, i):
    """Desde i (inicio de una sentencia) hasta su final: bloque {…} o hasta ';' (con if/else anidados)."""
    while i < len(s) and s[i].isspace():
        i += 1
    if i < len(s) and s[i] == "{":
        d = 0
        for j in range(i, len(s)):
            if s[j] == "{":
                d += 1
            elif s[j] == "}":
                d -= 1
                if d == 0:
                    return j + 1
        return len(s)
    m = re.match(r"if\s*\(", s[i:])
    if m:
        p = parentesis(s, i + m.end() - 1)
        f = fin_sentencia(s, p + 1)
        m2 = re.match(r"\s*else\b", s[f:])
        return fin_sentencia(s, f + m2.end()) if m2 else f
    d = 0
    for j in range(i, len(s)):
        if s[j] in "({[":
            d += 1
        elif s[j] in ")}]":
            d -= 1
        elif s[j] == ";" and d <= 0:
            return j + 1
    return len(s)


def fin_bloque(s, i):
    """Final del bloque {…} que contiene la posición i."""
    d = 0
    for j in range(i, len(s)):
        if s[j] == "{":
            d += 1
        elif s[j] == "}":
            if d == 0:
                return j
            d -= 1
    return len(s)


def tiene_o_fuera(cond, op):
    """¿Hay '||' (o '&&') fuera de paréntesis internos?"""
    d = 0
    for j in range(len(cond) - 1):
        if cond[j] == "(":
            d += 1
        elif cond[j] == ")":
            d -= 1
        elif d == 0 and cond[j:j + 2] == op:
            return True
    return False


def rangos_protegidos(s):
    """Lista de (inicio, fin, api) en posiciones del texto limpio."""
    rangos = []
    for m in re.finditer(r"\bif\s*\(", s):
        a = m.end() - 1
        b = parentesis(s, a)
        cond = s[a + 1:b]
        if "SDK_INT" not in cond:
            continue
        fin_then = fin_sentencia(s, b + 1)
        pos = None if tiene_o_fuera(cond, "||") else nivel_cond(cond, POSITIVOS)
        neg = None if tiene_o_fuera(cond, "&&") else nivel_cond(cond, NEGATIVOS)
        if pos:
            rangos.append((b + 1, fin_then, pos))
            if not tiene_o_fuera(cond, "||"):   # «SDK_INT >= N && usoNuevo()»: lo que va después del && también
                for rx, extra in POSITIVOS:
                    for mm in rx.finditer(cond):
                        v = valor_api(mm.group(1))
                        if v is not None:
                            rangos.append((a + 1 + mm.end(), b, v + extra))
        m2 = re.match(r"\s*else\b", s[fin_then:])
        if neg:
            if m2:
                ini = fin_then + m2.end()
                rangos.append((ini, fin_sentencia(s, ini), neg))
            cuerpo = s[b + 1:fin_then]
            if re.search(r"\b(return|throw)\b", cuerpo) and not m2:   # «if (SDK_INT < N) return;»: lo que sigue
                rangos.append((fin_then, fin_bloque(s, fin_then), neg))
    # ternario: SDK_INT >= N ? a : b
    for rx, extra in POSITIVOS:
        for m in rx.finditer(s):
            j = m.end()
            while j < len(s) and (s[j].isspace() or s[j] == ")"):
                j += 1
            if j < len(s) and s[j] == "?":
                v = valor_api(m.group(1))
                if v is None:
                    continue
                d = 0
                for k in range(j + 1, len(s)):
                    if s[k] in "({[":
                        d += 1
                    elif s[k] in ")}]":
                        d -= 1
                    if d < 0 or (d == 0 and s[k] in ":;"):
                        rangos.append((j + 1, k, v + extra))
                        break
    return rangos


class Fuente:
    def __init__(self, ruta):
        self.ruta = ruta
        self.texto = open(ruta, encoding="utf-8").read()
        self.limpio = limpiar(self.texto)
        self.inicio_linea = [0]
        for k, ch in enumerate(self.limpio):
            if ch == "\n":
                self.inicio_linea.append(k + 1)
        self.rangos = rangos_protegidos(self.limpio)

    def nivel_en(self, pos):
        return max([api for a, b, api in self.rangos if a <= pos < b] or [0])

    def linea(self, n):
        a = self.inicio_linea[n - 1] if 0 < n <= len(self.inicio_linea) else 0
        b = self.inicio_linea[n] if n < len(self.inicio_linea) else len(self.limpio)
        return a, b

    def nivel_linea(self, n, nombre=None):
        """Protección en la línea n; si se da el nombre (método, campo o clase), se mira dónde aparece."""
        a, b = self.linea(n)
        txt = self.limpio[a:b]
        if nombre:
            pos = [a + m.start() for m in re.finditer(r"\b%s\b" % re.escape(nombre), txt)]
            if pos:
                return min(self.nivel_en(p) for p in pos)
        k = a
        while k < b and self.limpio[k].isspace():
            k += 1
        return self.nivel_en(k)


# ───────────────────────── análisis ─────────────────────────
def compilar(src, salida):
    fuentes = []
    for raiz, _, archivos in os.walk(src):
        fuentes += [os.path.join(raiz, f) for f in archivos if f.endswith(".java")]
    gen = os.path.join(AQUI, "build/gen")
    if os.path.abspath(src) == os.path.join(AQUI, "src") and os.path.isdir(gen):
        for raiz, _, archivos in os.walk(gen):
            fuentes += [os.path.join(raiz, f) for f in archivos if f.endswith(".java")]
    env = dict(os.environ, JAVA_HOME=os.path.dirname(JDK))
    r = subprocess.run([os.path.join(JDK, "javac"), "-Xlint:-options", "--release", "8", "-nowarn", "-classpath", ANDROID_JAR,
                        "-d", salida] + fuentes, capture_output=True, text=True, env=env)
    if r.returncode != 0:
        print(r.stdout + r.stderr)
        print("No compila (si falta R.java, corre antes ./construir.sh).")
        sys.exit(2)
    return fuentes


def buscar_fuentes(src):
    """nombre de paquete/archivo -> Fuente"""
    tabla = {}
    for raiz, _, archivos in os.walk(src):
        for f in archivos:
            if f.endswith(".java"):
                ruta = os.path.join(raiz, f)
                texto = open(ruta, encoding="utf-8").read()
                m = re.search(r"^\s*package\s+([\w.]+)\s*;", texto, re.M)
                paquete = m.group(1).replace(".", "/") if m else ""
                tabla[(paquete, f)] = Fuente(ruta)
    return tabla


def nombre_visible(clave_miembro):
    return clave_miembro.split("(")[0].split(":")[0]


def analizar(src):
    api = Api(API_XML)
    fuentes = buscar_fuentes(src)
    clases = {}
    with tempfile.TemporaryDirectory() as tmp:
        compilar(src, tmp)
        archivos = []
        for raiz, _, fs in os.walk(tmp):
            archivos += [os.path.join(raiz, f) for f in fs if f.endswith(".class")]
        r = subprocess.run([os.path.join(JDK, "javap"), "-v", "-p"] + archivos, capture_output=True, text=True)
        for trozo in re.split(r"(?m)^(?=Classfile )", r.stdout):
            if "this_class" in trozo:
                c = leer_javap(trozo)
                clases[c.nombre] = c

    def fuente_de(c):
        paquete = c.nombre.rsplit("/", 1)[0] if "/" in c.nombre else ""
        return fuentes.get((paquete, c.fuente))

    def padres_app(nombre, visto=None):
        """Primer ancestro del framework de una clase de la app (y las interfaces)."""
        visto = visto or set()
        if nombre in visto:
            return []
        visto.add(nombre)
        if nombre in clases:
            c = clases[nombre]
            out = []
            for p in [c.super] + c.interfaces:
                if p:
                    out += padres_app(p, visto)
            return out
        return [nombre]

    def api_de(dueno, clave):
        """API mínima de un miembro (o clase si clave es None). None si no es del SDK."""
        if dueno in clases:   # clase de la app: lo heredado viene del framework
            if clave is None:
                return None
            c = clases[dueno]
            if any(m.nombre + m.desc == clave or m.nombre == clave for m in c.metodos):
                return None
            for p in padres_app(dueno):
                v = api.miembro(p, clave)
                if v is not None:
                    return v
            return None
        cs = api.clase(dueno)
        if cs is None:
            return None
        if clave is None:
            return cs
        v = api.miembro(dueno, clave)
        return max(cs, v) if v is not None else cs

    # 1) usos y llamadas internas
    usos = []   # dict
    metodos = {}
    llamantes = {}   # clave método app -> [(clase, metodo_llamante, linea)]
    for c in clases.values():
        for m in c.metodos:
            metodos[m.clave()] = (c, m)
    for c in clases.values():
        if c.nombre.split("/")[-1].startswith("R$") or c.nombre.endswith("/R"):
            continue
        f = fuente_de(c)
        for m in c.metodos:
            for linea, tipo, ref, op in m.refs:
                dueno, nom, desc = separar_ref(tipo, ref, c.nombre)
                if dueno is None:
                    continue
                if tipo in ("Method", "InterfaceMethod"):
                    clave = nom + desc
                    if dueno in clases:
                        llamantes.setdefault(resolver_app(clases, dueno, nom, desc), []).append((c, m, linea))
                elif tipo == "Field":
                    clave = nom
                else:
                    clave = None
                v = api_de(dueno, clave)
                if v and v > MIN_SDK:
                    usos.append(dict(clase=c, metodo=m, linea=linea, dueno=dueno, clave=clave, api=v, fuente=f,
                                     nombre=(nom if clave else dueno.split("/")[-1].split("$")[-1])))
            for linea, n, itf in m.indys:
                v = api_de(itf, None)
                if v and v > MIN_SDK:
                    usos.append(dict(clase=c, metodo=m, linea=linea, dueno=itf, clave=None, api=v, fuente=f,
                                     nombre=None))
                destino = c.bootstrap.get(n)
                if destino and destino[0] in clases:   # lambda o «this::metodo»: se llama desde aquí
                    llamantes.setdefault(resolver_app(clases, *destino), []).append((c, m, linea))
        # la clase misma: hereda o implementa algo nuevo
        for p in [c.super] + c.interfaces:
            v = api_de(p, None) if p else None
            if v and v > MIN_SDK:
                usos.append(dict(clase=c, metodo=None, linea=0, dueno=p, clave=None, api=v, fuente=f, nombre=None,
                                 decl=True))

    # 2) constantes copiadas por javac (no quedan en el bytecode): se buscan en el .java
    vistos = {(u["fuente"].ruta if u["fuente"] else "", u["linea"], u["dueno"], u["clave"]) for u in usos}
    for (paquete, archivo), f in fuentes.items():
        imports = {}
        for mm in re.finditer(r"^\s*import\s+([\w.]+)\s*;", f.limpio, re.M):
            imports[mm.group(1).split(".")[-1]] = mm.group(1)
        top = paquete + "/" + archivo[:-5] if paquete else archivo[:-5]
        for mm in re.finditer(r"\b((?:[A-Za-z_]\w*\.)*[A-Za-z_]\w*)\.([A-Z][A-Z0-9_]+)\b", f.limpio):
            calif, campo = mm.group(1), mm.group(2)
            partes = calif.split(".")
            dueno = None
            for k in range(len(partes), 0, -1):   # paquete.Clase.Interna
                cand = "/".join(partes[:k])
                if cand in api.clases:
                    dueno = cand + "".join("$" + p for p in partes[k:])
                    break
            if dueno is None and partes[0] in imports:
                dueno = imports[partes[0]].replace(".", "/") + "".join("$" + p for p in partes[1:])
            if dueno is None and partes[0] in ("Build",):
                dueno = "android/os/" + "$".join(partes)
            if dueno is None or dueno not in api.clases:
                continue
            v = api_de(dueno, campo)
            if v and v > MIN_SDK:
                linea = f.limpio.count("\n", 0, mm.start()) + 1
                if (f.ruta, linea, dueno, campo) in vistos:
                    continue
                vistos.add((f.ruta, linea, dueno, campo))
                nivel = f.nivel_en(mm.start())
                usos.append(dict(clase=clases.get(top), metodo=metodo_en_linea(clases, top, linea), linea=linea,
                                 dueno=dueno, clave=campo, api=v, fuente=f, nombre=campo, constante=True, nivel_fijo=nivel))

    # 3) protección de cada método por quién lo llama
    def sobrescribe(c, m):
        if m.nombre in ("<init>", "<clinit>") or m.nombre.startswith("lambda$"):
            return m.nombre.startswith("lambda$")   # las lambdas las llama Android (su línea ya está en el if)
        for p in padres_app(c.nombre):
            if api.miembro(p, m.nombre + m.desc) is not None:
                return True
        return False

    nivel_met = {}
    for k, (c, m) in metodos.items():
        nivel_met[k] = INF if (llamantes.get(k) and not sobrescribe(c, m)) else 0
    cambio = True
    while cambio:
        cambio = False
        for k, lista in llamantes.items():
            if nivel_met.get(k, 0) == 0 and not lista:
                continue
            if k not in nivel_met or sobrescribe(*metodos[k]):
                continue
            nuevo = INF
            for c, m, linea in lista:
                f = fuente_de(c)
                n_linea = f.nivel_linea(linea, k[1] if not k[1].startswith("lambda$") else None) if f else 0
                nuevo = min(nuevo, max(n_linea, nivel_met.get(m.clave(), 0)))
            if nuevo != nivel_met[k]:
                nivel_met[k] = nuevo
                cambio = True

    # 4) veredicto
    sin_proteger, protegidos, avisos = [], [], []
    for u in usos:
        f = u["fuente"]
        if u.get("decl"):
            nivel = 0
            razon = "la clase entera"
        else:
            if "nivel_fijo" in u:
                n_linea = u["nivel_fijo"]
            else:
                n_linea = f.nivel_linea(u["linea"], u["nombre"]) if f else 0
            n_met = nivel_met.get(u["metodo"].clave(), 0) if u["metodo"] else 0
            nivel = max(n_linea, n_met)
            razon = "if en la línea" if n_linea >= u["api"] else ("solo se llama desde bloques protegidos" if n_met >= u["api"] else "")
        u["nivel"], u["razon"] = nivel, razon
        if nivel >= u["api"]:
            protegidos.append(u)
        elif u.get("constante"):
            avisos.append(u)
        else:
            sin_proteger.append(u)
    return api, sin_proteger, protegidos, avisos


def resolver_app(clases, dueno, nom, desc):
    """Método de la app al que va una llamada (busca en la clase y sus padres de la app)."""
    c = dueno
    while c in clases:
        for m in clases[c].metodos:
            if m.nombre == nom and m.desc == desc:
                return m.clave()
        c = clases[c].super
    return (dueno, nom, desc)


def metodo_en_linea(clases, top, linea):
    mejor, ancho = None, INF
    for c in clases.values():
        if c.nombre == top or c.nombre.startswith(top + "$"):
            for m in c.metodos:
                if m.lineas:
                    a, b = min(n for _, n in m.lineas), max(n for _, n in m.lineas)
                    if a <= linea <= b and b - a < ancho:
                        mejor, ancho = m, b - a
    return mejor


def texto_uso(u):
    d = u["dueno"].replace("/", ".")
    if u["clave"] is None:
        return "clase " + d
    return d + "." + nombre_visible(u["clave"]) + ("()" if "(" in u["clave"] else "")


def donde(u):
    f = u["fuente"]
    ruta = (os.path.relpath(f.ruta, AQUI) if f.ruta.startswith(AQUI + os.sep) else f.ruta) if f else "?"
    met = u["metodo"]
    clase = u["clase"].nombre.split("/")[-1] if u["clase"] else "?"
    nombre_met = met.nombre if met else "(declaración)"
    return "%s:%s  %s.%s" % (ruta, u["linea"], clase, nombre_met)


# ───────────────────────── manifiesto ─────────────────────────
NOTAS_MANIFIESTO = {
    "android.permission.POST_NOTIFICATIONS": ("En Android 13+ hay que pedirlo a la persona; en 10-12 no existe y las notificaciones salen sin pedir.",
                                              r"POST_NOTIFICATIONS"),
    "android.permission.FOREGROUND_SERVICE_SPECIAL_USE": ("Android 14+ exige el tipo del servicio en primer plano; en 10-13 se ignora.",
                                                          r"startForeground|FOREGROUND_SERVICE_TYPE"),
    "android.permission.FOREGROUND_SERVICE": ("Desde Android 9; en 12+ no se puede arrancar el servicio desde el fondo (salvo al prender el teléfono y otras excepciones).",
                                              r"startForegroundService|startService"),
    "android.permission.REQUEST_INSTALL_PACKAGES": ("La persona debe permitir «instalar apps desconocidas» la primera vez (Android 8+).",
                                                    r"canRequestPackageInstalls|ACTION_MANAGE_UNKNOWN_APP_SOURCES|ACTION_INSTALL_PACKAGE|PackageInstaller"),
    "android.permission.RECEIVE_BOOT_COMPLETED": ("Android 15 prohíbe arrancar algunos tipos de servicio (dataSync, camera, mediaPlayback, phoneCall, microphone…) desde BOOT_COMPLETED; specialUse no está en esa lista.",
                                                  r"BOOT_COMPLETED|startForegroundService"),
    "android.permission.USE_BIOMETRIC": ("Desde Android 9 (BiometricPrompt). En 10 no existen setAllowedAuthenticators ni algunas opciones de 11+.",
                                         r"BiometricPrompt|setAllowedAuthenticators|setDeviceCredentialAllowed"),
}
NOTAS_ATRIBUTOS = {
    "foregroundServiceType": "En Android 10-13 el tipo es opcional; en 14+ es obligatorio y debe coincidir con startForeground(…, tipo).",
    "enableOnBackInvokedCallback": "Android 13+: el «atrás» va por OnBackInvokedCallback; en 10-12 se ignora y sigue llegando onBackPressed().",
    "exported": "Obligatorio desde Android 12 para todo lo que tenga intent-filter.",
}


def revisar_manifiesto(ruta, api, src):
    if not os.path.exists(ruta):
        return []
    ns = "{http://schemas.android.com/apk/res/android}"
    arbol = ET.parse(ruta)
    codigo = ""
    for raiz, _, fs in os.walk(src):
        for f in fs:
            if f.endswith(".java"):
                p = os.path.join(raiz, f)
                for n, l in enumerate(open(p, encoding="utf-8"), 1):
                    codigo += "%s:%d: %s\n" % (os.path.relpath(p, AQUI), n, l.strip())
    salida = []
    attr_api = api.clases.get("android/R$attr", {}).get("miembros", {})
    perm_api = api.clases.get("android/Manifest$permission", {}).get("miembros", {})
    ignorados = {}
    for el in arbol.iter():
        for k in el.attrib:
            if k.startswith(ns):
                nombre = k[len(ns):]
                v = attr_api.get(nombre)
                if v and v > MIN_SDK:
                    ignorados.setdefault(nombre, (v, el.tag))
        if el.tag == "property":
            ignorados.setdefault("<property>", (31, "property"))
    for nombre, (v, tag) in sorted(ignorados.items()):
        salida.append("  ignorado antes de %s: %s (en <%s>) — está bien. %s" % (android(v), nombre, tag, NOTAS_ATRIBUTOS.get(nombre, "")))
    for el in arbol.iter("uses-permission"):
        p = el.get(ns + "name")
        corto = p.split(".")[-1]
        v = perm_api.get(corto)
        nota = NOTAS_MANIFIESTO.get(p)
        if (v and v > MIN_SDK) or nota:
            texto, patron = nota if nota else ("", corto)
            lineas = [l for l in codigo.splitlines() if re.search(patron, l.split(": ", 1)[-1])][:4]
            desde = (" (existe desde %s)" % android(v)) if v and v > MIN_SDK else ""
            salida.append("  ojo: %s%s. %s" % (corto, desde, texto))
            for l in lineas:
                salida.append("       código → " + (l[:150]))
            if not lineas:
                salida.append("       código → (no se encontró dónde lo maneja)")
    for el in arbol.iter("service"):
        t = el.get(ns + "foregroundServiceType")
        if t:
            lineas = [l for l in codigo.splitlines() if "startForeground(" in l]
            salida.append("  ojo: servicio %s con foregroundServiceType=%s. %s" % (el.get(ns + "name"), t, NOTAS_ATRIBUTOS["foregroundServiceType"]))
            for l in lineas:
                salida.append("       código → " + l[:150])
    return salida


def main():
    ap = argparse.ArgumentParser(description="Revisa usos de Android más nuevo que el 10 sin proteger con SDK_INT.")
    ap.add_argument("--src", default=os.path.join(AQUI, "src"))
    ap.add_argument("--manifest", default=None)
    ap.add_argument("--todo", action="store_true", help="lista también los usos protegidos")
    a = ap.parse_args()
    manifest = a.manifest or (os.path.join(AQUI, "AndroidManifest.xml") if os.path.abspath(a.src) == os.path.join(AQUI, "src") else None)
    if not os.path.exists(API_XML):
        print("FALTA %s (la tabla de versiones del SDK)." % API_XML)
        sys.exit(2)
    api, malos, buenos, avisos = analizar(a.src)
    print("Fuente de datos: %s" % API_XML)
    print("App: minSdk %d (Android 10). Se revisa todo lo que pide más que eso.\n" % MIN_SDK)
    if malos:
        print("SIN PROTEGER (fallaría en Android viejo):")
        for u in sorted(malos, key=lambda u: (u["fuente"].ruta if u["fuente"] else "", u["linea"])):
            print("  %s → %s, existe desde %s" % (donde(u), texto_uso(u), android(u["api"])))
        print()
    if avisos:
        print("AVISO, no cuenta como error (constante que javac copia como número: no se cae, pero antes de esa versión")
        print("Android no la conoce y la ignora; revisar a mano que eso esté bien):")
        for u in sorted(avisos, key=lambda u: (u["fuente"].ruta if u["fuente"] else "", u["linea"])):
            print("  %s → %s, existe desde %s" % (donde(u), texto_uso(u), android(u["api"])))
        print()
    print("Protegidos: %d usos de API > %d están dentro de un if SDK_INT >= N." % (len(buenos), MIN_SDK))
    if a.todo:
        for u in sorted(buenos, key=lambda u: (u["fuente"].ruta if u["fuente"] else "", u["linea"])):
            print("  ok %s → %s (API %d; %s)" % (donde(u), texto_uso(u), u["api"], u["razon"]))
    if manifest:
        print("\nManifiesto (%s):" % os.path.relpath(manifest, AQUI))
        for l in revisar_manifiesto(manifest, api, a.src):
            print(l)
    print("\nVERSIONES: %d usos sin proteger" % len(malos))
    sys.exit(1 if malos else 0)


if __name__ == "__main__":
    main()
