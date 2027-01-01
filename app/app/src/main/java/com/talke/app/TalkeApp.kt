package com.talke.app

import android.app.Application
import com.talke.euicc.EuiccRepository

class TalkeApp : Application() {

    /** one repository for the process: opening readers twice at once is a bad idea. */
    val euicc: EuiccRepository by lazy { EuiccRepository(this) }
}
