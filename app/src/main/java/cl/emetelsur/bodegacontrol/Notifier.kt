package cl.emetelsur.bodegacontrol

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/** Notificaciones del sistema para avisos de quiebre de stock. */
internal object Notifier {
    private const val CHANNEL = "quiebre"
    private const val CHANNEL_REPORT = "informes"

    fun canNotify(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED

    private fun ensureChannel(ctx: Context, id: String = CHANNEL, name: String = "Quiebre de stock",
                              description: String = "Avisa cuando un material baja de su stock mínimo",
                              importance: Int = NotificationManager.IMPORTANCE_HIGH) {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(id) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(id, name, importance).apply { this.description = description }
                )
            }
        }
    }

    /** Aviso del informe programado; al tocarlo se abre el menú para enviarlo. */
    fun notifyReport(ctx: Context, text: String, open: PendingIntent) {
        if (!canNotify(ctx)) return
        ensureChannel(
            ctx, CHANNEL_REPORT, "Informe programado",
            "Avisa cuando el informe automático está listo para enviar", NotificationManager.IMPORTANCE_DEFAULT
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL_REPORT)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle("Informe de bodega listo")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(7001, n) }
    }

    fun notifyBreak(ctx: Context, item: MaterialItem) {
        if (!canNotify(ctx)) return
        ensureChannel(ctx)
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val text = if (item.qty == 0) "${item.name} (${item.code}): sin stock."
        else "${item.name} (${item.code}): quedan ${item.qty}, mínimo ${item.minQty}."
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("Quiebre de stock · ${item.company}")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        runCatching {
            NotificationManagerCompat.from(ctx).notify((item.company + item.code).hashCode(), n)
        }
    }
}
