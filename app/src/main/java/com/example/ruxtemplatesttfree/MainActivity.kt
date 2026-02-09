package com.example.ruxtemplatesttfree

import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.leitianpai.robotsdk.RobotService
import com.leitianpai.robotsdk.callback.SensorCallback
import com.leitianpai.robotsdk.commandlib.Light
import com.leitianpai.robotsdk.message.ActionMessage
import com.leitianpai.robotsdk.message.AntennaLightMessage

class MainActivity : AppCompatActivity() {
    private var mRobotService: RobotService? = null
    @Volatile
    private var motorReady: Boolean = false  // Flag que indica si el servo tiene alimentación
    private val motorMessage = ActionMessage() // Mensajes para solicitar acciones al robot
    private val antennaLightMessage = AntennaLightMessage() // Mensajes para solicitar acciones al robot

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        mRobotService = RobotService.getInstance(this) // Solicitar una instancia de RobotService

        // NOTA: las siguientes líneas son necesarias para usar los motores, eliminar si no se requiere
        Thread {
            mRobotService?.robotOpenMotor()
            motorReady = true
        }.start()

        // NOTA: hay que definir en esta actividad el callback onRequestPermissionResult()
        STTManager.checkMicPermission(this, {
            initSTT()
        })

        val helloButton = findViewById<Button>(R.id.buttonHello)
        val text = findViewById<TextView>(R.id.textView)

        helloButton.setOnClickListener {
            STTManager.listen(
                recognizerName = "free",
                onSuccess = { result, score ->
                    mRobotService?.robotStopExpression()
                    if (score > -4000) {
                        mRobotService?.robotPlayTTs(result)
                    } else {
                        mRobotService?.robotPlayTTs("Perdona, no te he entendido bien")
                    }
                },
                onFail = {
                    mRobotService?.robotStopExpression()
                    text.text = "Error"
                },
                timeoutMs = 2000
            )
            mRobotService?.robotStartExpression("h0046")

//            mRobotService?.robotPlayTTs("Hola") // TTS
//            expressionChange("h0002") // Expresiones
//            executeAction() // Movimientos
//            mRobotService?.robotControlSound("a0094") // Efectos de sonido
//            lightAntenna()

        }
        setSensorCallbacks()
    }

    override fun onDestroy() {
        super.onDestroy()
        mRobotService?.let {
            it.robotCloseMotor()
            it.robotCloseSensor()
            it.robotCloseAntennaLight()
            it.unbindService()
        }
        STTManager.shutdown()
    }

    /**
     * @brief Demostración de cómo iniciar, cambiar y terminar una expresión facial
     * @param expression: expresión facial a ejecutar. Formato hdddd
     *                    (consulatar el listado en la documentación oficial)
     */
    fun expressionChange(expression: String) {
        val handler = Handler(Looper.getMainLooper())

        mRobotService?.robotStartExpression(expression) // Mostrar una expresión

        handler.postDelayed({
            mRobotService?.robotChangeExpression("h0119") // Cambiar de expresión
        }, 5000) // Después de 5 segundos
        handler.postDelayed({
            // NOTA: las expresiones permancen hasta que indiquemos manualmente que terminen
            mRobotService?.robotStopExpression() // Parar la expresión
        }, 10000) // Después de 10 segundos
    }

    /**
     * @brief Demostración de cómo encomendar la ejecución de una acción (movimiento)
     */
    fun executeAction() {
        val handler = Handler(Looper.getMainLooper())

        if (!motorReady) {
            handler.postDelayed({executeAction()}, 500) // Esperar a que el servo
                                                                       // tenga alimentación
            return
        }

        motorMessage.set(
            35, // number: Robot action number
            3, // speed: Robot execution speed.
            3 // stepNum: Robot step count.
        )
        mRobotService?.robotActionCommand(motorMessage)
    }

    /**
     * @brief Demostración de cómo añadir callbacks a los sensores
     */
    fun setSensorCallbacks() {
        val callback: SensorCallback = object : SensorCallback {
            override fun onTapResponse() {
                println("tap") // Pulsación en la cabeza
                mRobotService?.robotControlSound("a0094")
            }
            override fun onDoubleTapResponse() {
                println("double tap") // Doble pulsación en la cabeza
            }
            override fun onLongPressResponse() {
                println("long") // Pulsación larga en la cabeza
            }
            override fun onFallBackend() {
                println("back") // Detección de precipicio detrás
            }
            override fun onFallForward() {
                println("forward") // Detección de precipicio delante
            }
            override fun onFallRight() {
                println("right") // Detección de precipicio a la derecha
            }
            override fun onFallLeft() {
                println("left") // Detección de precipicio a la izquierda
            }
            override fun onTof() { // Detección de obstáculo
                println("object")
            }
        }
        // NOTA: debemos atrasar el encendido de los sensores unos milisegundos desde el onCreate
        // de la actividad para que el SDK esté preparado
        Thread {
            Thread.sleep(500)
            mRobotService?.robotOpenSensor()
            mRobotService?.robotRegisterSensorCallback(callback)
        }.start()
    }

    /**
     * @brief Demostración del uso de las luces de las antenas
     */
    fun lightAntenna() {
        val handler = Handler(Looper.getMainLooper())

        antennaLightMessage.set(Light.PURPLE);
        mRobotService?.robotAntennaLight(antennaLightMessage);

        handler.postDelayed({
            mRobotService?.robotCloseAntennaLight()
        },10000)
    }

    /**
     * @brief inicializa el el controlador de STT y añade los reconocedores necesarios
     */
    private fun initSTT() {
        STTManager.init(this)
        STTManager.addKeyphraseRecognizer("activation", "hola", 4)
    }

    /**
     * @brief Callback que recibe la respuesta a la solicitud de permisos (micrófono para el STT)
     */
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == STTManager.REQUEST_RECORD_AUDIO) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                initSTT()
            } else {
                Toast.makeText(this, "El micrófono es necesario", Toast.LENGTH_LONG).show()
                // NOTA: falta por añadir aquí el código para reintentar pedir el permiso
                //       (llamada a STTManager.checkMicPermission) o establecer una versión de la
                //       APP que no requiera de STT
            }
        }
    }

}

