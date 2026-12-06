package pl.cherryjuice.otc.ui

import pl.cherryjuice.otc.payment.PaymentOutcome

internal enum class PaymentScreenKind { SENT, RECEIVED, PENDING, CANCELLED, ERROR }

/** Success is derived only from verified PaymentEngine outcomes, never from transport discovery. */
internal data class PaymentScreenResult(
    val kind:PaymentScreenKind,val title:String,val detail:String,
    val amount:ULong?=null,val reference:String?=null
) {
    companion object {
        fun from(outcome:PaymentOutcome,amount:ULong?=null,recovery:Boolean=false):PaymentScreenResult=when(outcome) {
            is PaymentOutcome.Delivered->PaymentScreenResult(PaymentScreenKind.SENT,"Płatność dostarczona",
                "Potwierdzenie odbiorcy zostało zweryfikowane.",amount,outcome.txId.copy().take(6).joinToString(""){ "%02x".format(it.toInt() and 255) })
            is PaymentOutcome.Received->PaymentScreenResult(PaymentScreenKind.RECEIVED,
                if(recovery)"Odbiór potwierdzony" else "Płatność odebrana",
                if(recovery)"Potwierdzono istniejący transfer bez podwójnego zaliczenia." else "Płatność została zweryfikowana i zapisana w portfelu.",amount,outcome.coinId.copy().take(6).joinToString(""){ "%02x".format(it.toInt() and 255) })
            is PaymentOutcome.Pending->PaymentScreenResult(PaymentScreenKind.PENDING,"Płatność oczekuje",
                "Nie potwierdzono zakończenia operacji. Środki mogą pozostać zablokowane. Nie wysyłaj nowej płatności; sprawdź status transferów.",amount,outcome.txId.copy().take(6).joinToString(""){ "%02x".format(it.toInt() and 255) })
            PaymentOutcome.Cancelled->cancelled()
        }
        fun cancelled()=PaymentScreenResult(PaymentScreenKind.CANCELLED,"Anulowano",
            "Przerwano bieżącą próbę. Wcześniej podpisane transfery pozostają w swoim dotychczasowym stanie.")
        fun error(reason:String)=PaymentScreenResult(PaymentScreenKind.ERROR,"Nie potwierdzono płatności",
            reason+" Sprawdź historię i status transferów przed ponowieniem. Przerwanie połączenia nie przywraca podpisanych środków.")
        fun searchError(reason:String)=PaymentScreenResult(PaymentScreenKind.ERROR,"Nie udało się połączyć",
            reason+" Zbliż telefony i sprawdź status transferów przed ponowną próbą.")
    }
}
