package xusu616.vormor.scantranslate.backend

import java.io.IOException

open class BackendException(message: String) : IOException(message)

class RequestCancelledException : BackendException("操作已取消")

