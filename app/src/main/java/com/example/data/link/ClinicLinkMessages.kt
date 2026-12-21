package com.example.data.link

object ClinicLinkMessages {
    const val SUCCESS = "Relógio vinculado ao seu prontuário com sucesso!"
    const val INVALID = "Código inválido. Confira os 8 caracteres com a equipe."
    const val EXPIRED = "Este código expirou ou já foi usado. Peça um novo código à equipe."
    const val CONFLICT = "Este relógio já está vinculado a outro paciente. Avise a equipe."
    const val PENDING = "Código salvo! Assim que você conectar o relógio, o vínculo será concluído automaticamente"
    const val NETWORK = "Não foi possível vincular agora. O código ficou salvo para tentar novamente."
    const val INCOMPLETE = "Digite o código de 8 caracteres informado pela equipe."
    const val LINKED_STATUS = "Relógio vinculado ao prontuário."
    const val PENDING_STATUS = "Código salvo. O vínculo termina quando o relógio conectar."
    const val UNLINKED_STATUS = "Ainda não vinculado à clínica."
}
