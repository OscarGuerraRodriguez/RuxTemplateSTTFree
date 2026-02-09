package com.example.ruxtemplatesttfree

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import edu.cmu.pocketsphinx.*
import java.io.File
import org.json.JSONObject

object STTManager : RecognitionListener {
    private lateinit var recognizer: SpeechRecognizer

    private lateinit var basePath: File
    private lateinit var categoryFile: JSONObject
    private lateinit var cacheDir: File

    private var currentSearch: String? = null
    private var safeScore = 0
    private var keyphaseRecognizers = hashSetOf<String>()
    private var activeRecognizers = hashSetOf<String>()

    private var successCallback: ((String, Int) -> Unit)? = null
    private var failCallback: (() -> Unit)? = null
    var startSpeechCallback: (() -> Unit)? = null
    var endSpeechCallback: (() -> Unit)? = null

    /**
     * @brief Inicializa el servicio de STT
     * @param appContext: contexto de la actividad en la que se colicita el servicio
     * @param acousticModelDir: Dirección dentro del assets/sync del modelo acústico. Por defecto es-es
     * @param dictionaryFile: Dirección dentro del assets/sync del diccionario fonético. Por defecto es.dict
     * @param minScore: Puntuación a partir de la cual consideramos seguro asumir que un match es
     *                  correcto. Se usa para la parada temprana en detección por categorías
     * @param catFile: Archivo json que almacena las categoría (Se genera automáticamente con el script proporcionado). Por defecto "cat.json"
     * @param lmFile: Archivo del modelo de lenguaje usado para el reconocimiento libre
     */
    fun init(
        appContext: Context,
        acousticModelDir: String = "es-es",
        dictionaryFile: String = "es.dict",
        minScore: Int = -10000,
        catFile: String = "cat.json",
        lmFile: String = "es.lm"
    ) {
        this.safeScore = minScore
        val assets = Assets(appContext)
        basePath = assets.syncAssets()

        val modelDir = File(basePath, acousticModelDir)
        val dictDir = File(basePath, dictionaryFile)

        cacheDir = appContext.cacheDir

        recognizer = SpeechRecognizerSetup.defaultSetup()
            .setAcousticModel(modelDir)
            .setDictionary(dictDir)
            .recognizer

        recognizer.addListener(this)

        val jsonFile = File(basePath, catFile)
        val jsonString = jsonFile.readText(Charsets.UTF_8)
        categoryFile = JSONObject(jsonString)

        val lm = File(basePath, lmFile)
        recognizer.addNgramSearch("free", lm)
    }

    /**
     * @brief Añade un reconocedor de gramáticas. Sirve tanto para gramáticas de categorías como
     *        gramáticas normales
     * @param recognizerName: Nombre con el que identificaremos al reconocedor
     * @param grammarFileName: Ruta dentro assets/sync de la gramática
     */
    fun addGrammarRecognizer(recognizerName: String, grammarFileName: String) {
        val grammarFile = File(basePath, grammarFileName)
        recognizer.addGrammarSearch(recognizerName, grammarFile)
        activeRecognizers.add(recognizerName)

    }

    /**
     * @brief Añade un reconocedor de frases clave.
     * @param recognizerName: Nombre con el que identificaremos al reconocedor
     * @param keyPhrase: frase a detectar
     * @param senstivity: error máximo permitido, expresado en notación científica: 1e-{sensitivity}.
     */
    fun addKeyphraseRecognizer(recognizerName: String, keyPhrase: String, senstivity: Int) {
        val file = File(cacheDir, "keyword_${recognizerName}_temp.txt")
        val content = "$keyPhrase /1e-$senstivity/"
        file.writeText(content)
        recognizer.addKeywordSearch(recognizerName, file)
        keyphaseRecognizers.add(recognizerName)
        activeRecognizers.add(recognizerName)
    }

    /**
     * @brief Función para empezar un reconocimiento
     * @param recognizerName: reconocedor a usar (debe estar previamente definido)
     * @param timeoutMs: segundos de silencio tras los que se considera que el usuario ha terminado
     *                   de hablar. Es opcional, pero si no lo indicamos debemos llamar a stop()
     *                   manualmente para ver los resultados. Solo se recomienda omitirlo para el
     *                   reconocimiento de frases clave.
     * @param onSuccess: callback para cuando la escucha sea exitosa. Recibe la hipótesis más
     *                   probable y un score normalizado para determinar la calidad de la detección
     * @param onFail: callback para cuando la escucha falle
     * @return: true si se pudo iniciar la escucha, false en caso contrario
     */
    fun listen(
        recognizerName: String,
        timeoutMs: Int? = null,
        onSuccess: (String, Int) -> Unit,
        onFail: () -> Unit
    ) : Boolean {

        if (successCallback != null) {
            return false
        }

        check(recognizerName in activeRecognizers + "free") {"[!] Error: El reconocedor ${recognizerName} no ha sido registrado previamente"}

        currentSearch = recognizerName
        successCallback = onSuccess
        failCallback = onFail

        if (timeoutMs != null) {
            recognizer.startListening(recognizerName, timeoutMs)
        } else {
            recognizer.startListening(recognizerName)
        }

        return true
    }


    /**
     * @brief Detiene la escucha activa
     */
    fun stop() {
        recognizer.stop()
        clearCallbacks()
    }

    /**
     * @brief Libera recursos (llamar en onDestroy / onCleared)
     */
    fun shutdown() {
        clearCallbacks()
        recognizer.shutdown()
    }

    /**
     * @brief devuelve la categoría a la que pertenece una cadena, o nulo si no pertenece a ninguna
     *        del reconocedor activo
     */
    private fun getCategory(text: String) : String? {
        currentSearch?.let {
            if (!categoryFile.has(it)) return null

            val grammar = categoryFile.getJSONObject(it)

            for (category in grammar.keys()) {
                val array = grammar.getJSONArray(category)

                for (i in 0 until array.length()) {
                    if (array.getString(i).equals(text, ignoreCase = true)) {
                        return category
                    }
                }
            }
        }
        return null
    }

    val REQUEST_RECORD_AUDIO = 1

    /**
     * @brief Comprueba si la aplicación tiene permiso para poder usar el micrófono, y lo solicita
     *        en caso de que no
     * @param requestingActivity: actividad que solicita el permiso
     * @param onAlreadyGranted: lambda a ejecutar si se cuenta con el permiso
     */
    fun checkMicPermission(requestingActivity: Activity, onAlreadyGranted: (() -> Unit)?) {
        if (ContextCompat.checkSelfPermission(requestingActivity, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {
            // El permiso no está concedido
            ActivityCompat.requestPermissions(
                requestingActivity,
                arrayOf(Manifest.permission.RECORD_AUDIO),
                REQUEST_RECORD_AUDIO
            )
        } else {
            onAlreadyGranted?.invoke()
        }
    }

    // ================= RecognitionListener =================

    /**
     * @brief Callback llamado automáticamente cundo la escucha concluye (llamada a stop())
     */
    override fun onResult(hypothesis: Hypothesis?) {
        if (hypothesis == null) {
            failCallback?.invoke()
            clearCallbacks()
            return
        }

        val text = hypothesis.hypstr
        val score = hypothesis.bestScore
        val category = getCategory(text)

        val normalizedScore = score / text.split(" ").size
        successCallback?.invoke((category ?: text), normalizedScore)
        clearCallbacks()
    }

    /**
     * @brief Callback invocado cuando el reconocedor tiene una hipótesis para lo escuchado hasta
     *        el momento
     */
    override fun onPartialResult(hypothesis: Hypothesis?) {
        hypothesis ?: return

        if (currentSearch in keyphaseRecognizers) {
            successCallback?.invoke("keyword", 0)
            clearCallbacks()
            recognizer.stop()
        }

        val text = hypothesis.hypstr
        val category = getCategory(text) ?: return

        val score = hypothesis.bestScore
        val normalizedScore = score / text.split(" ").size

        if ( normalizedScore > safeScore) {
            successCallback?.invoke(category, normalizedScore)
            clearCallbacks()
        }
    }

    /**
     * @brief Callback invocado cuando se detecta el silencio de duración especificada al llamar a listen
     */
    override fun onTimeout() {
        recognizer.stop()
    }

    /**
     * @brief Callback invocado cuando ocurre algún error con la detección
     */
    override fun onError(e: Exception?) {
        failCallback?.invoke()
        clearCallbacks()
    }

    /**
     * @brief Callback invocado cuando se detecta que el usuario empieza a hablar
     */
    override fun onBeginningOfSpeech() {
        startSpeechCallback?.invoke()
    }

    /**
     * @brief Callback invocado cuando se detecta que el usuario termina de hablar
     */
    override fun onEndOfSpeech() {
        endSpeechCallback?.invoke()
    }

    /**
     * @brief Elimina los callbacks definidos por la última escucha
     */
    private fun clearCallbacks() {
        successCallback = null
        failCallback = null
        currentSearch = null
    }
}