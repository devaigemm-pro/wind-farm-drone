package com.coreinsight.drone.ui.campaigns

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import com.coreinsight.drone.databinding.FragmentTurbineSelectBinding
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class TurbineSelectFragment : Fragment() {

    private var _binding: FragmentTurbineSelectBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentTurbineSelectBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
